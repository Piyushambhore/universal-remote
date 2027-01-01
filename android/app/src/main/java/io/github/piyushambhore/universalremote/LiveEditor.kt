package io.github.piyushambhore.universalremote

import android.content.Context
import android.graphics.Rect
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

// The editor owns only the current, uncommitted IME composition. A correction
// to a committed range cannot be mapped reliably to a remote text selection.
internal class Composition(private val emit: (String, String) -> Boolean) {
    private var draft = ""
    private var open = true
    fun close() { open = false; draft = "" }
    fun compose(value: String): Boolean {
        if (!open || value.length > 80) return false
        draft = value
        return true
    }
    fun finish(): Boolean = commit(draft)
    fun commit(value: String): Boolean {
        if (!open) return false
        draft = ""
        if (value.isEmpty()) return true
        if (value == "\n" || value == "\r\n") return emit("key", "enter")
        if (value == "\t") return emit("key", "tab")
        if (value.length > 80 || !value.toByteArray().toString(Charsets.UTF_8).equals(value) ||
            value.any { it.isISOControl() || it == '\u2028' || it == '\u2029' }) return false
        return emit("text", value)
    }
    fun erase(before: Int, after: Int): Boolean =
        open && draft.isEmpty() && before == 1 && after == 0 && emit("key", "backspace")

    fun key(name: String): Boolean {
        if (name == "backspace") return erase(1, 0)
        return finish() && emit("key", name)
    }
}

// No editable history, saved view state, surrounding text, or autofill.
internal class LiveEditor(
    context: Context,
    private val transmit: (String, String) -> Boolean,
    private val error: () -> Unit
) : View(context) {
    private var edit: Composition? = null
    private var armed = false
    private var lastAutoArmEpoch = 0L
    private var armAttempts = 0
    private val ime get() = context.getSystemService(InputMethodManager::class.java)

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        isSaveEnabled = false
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        contentDescription = "Start live typing in the selected computer window"
        setOnClickListener { armAndShow(retryIfWindowSettling = true) }
    }

    fun armAndShow(retryIfWindowSettling: Boolean = true) {
        if (!isAttachedToWindow) return
        if (!hasWindowFocus()) {
            if (retryIfWindowSettling && armAttempts < 5) {
                armAttempts++
                postDelayed({ armAndShow(retryIfWindowSettling = true) }, 80L)
            } else {
                error()
            }
            return
        }
        armAttempts = 0
        stop()
        if (!requestFocus()) {
            error()
            return
        }
        if (!transmit("key", "arm")) {
            error()
            return
        }
        armed = true
        edit = Composition(transmit)
        showImeNow()
    }

    private fun showImeNow() {
        ime.restartInput(this)
        ime.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
        // Android 11-15 (including Nothing OS immersive mode) reliably shows IME via WindowInsetsControllerCompat.
        ViewCompat.getWindowInsetsController(this)?.show(WindowInsetsCompat.Type.ime())
        postDelayed({
            if (isAttachedToWindow && armed && isFocused && hasWindowFocus()) {
                ime.showSoftInput(this, 0)
                ViewCompat.getWindowInsetsController(this)?.show(WindowInsetsCompat.Type.ime())
            }
        }, 90L)
    }

    fun applyAutoArm(epoch: Long) {
        if (epoch <= 0L || epoch == lastAutoArmEpoch) return
        lastAutoArmEpoch = epoch
        armAttempts = 0
        post {
            if (isAttachedToWindow) armAndShow(retryIfWindowSettling = true)
        }
    }

    fun disarm() {
        armAttempts = 0
        stop()
    }

    private fun stop() {
        edit?.close()
        edit = null
        armed = false
    }

    override fun onDetachedFromWindow() {
        armAttempts = 0
        stop()
        super.onDetachedFromWindow()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        if (!hasWindowFocus) stop()
        super.onWindowFocusChanged(hasWindowFocus)
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previous: Rect?) {
        if (!gainFocus) stop()
        super.onFocusChanged(gainFocus, direction, previous)
    }

    override fun onCheckIsTextEditor() = true

    private fun checked(source: Composition?, action: (Composition) -> Boolean): Boolean {
        if (!armed || !isFocused || !hasWindowFocus() || source == null || source !== edit) return false
        if (action(source)) return true
        stop()
        error()
        return false
    }

    fun shortcut(name: String) {
        if (!armed) { error(); return }
        checked(edit) { it.key(name) }
    }

    private fun handle(source: Composition?, event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN || KeyEvent.isModifierKey(event.keyCode)) return true
        val name = when (event.keyCode) {
            KeyEvent.KEYCODE_DEL -> "backspace"
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> "enter"
            KeyEvent.KEYCODE_TAB -> "tab"
            KeyEvent.KEYCODE_DPAD_LEFT -> "left"
            KeyEvent.KEYCODE_DPAD_RIGHT -> "right"
            KeyEvent.KEYCODE_DPAD_UP -> "up"
            KeyEvent.KEYCODE_DPAD_DOWN -> "down"
            KeyEvent.KEYCODE_PAGE_UP -> "previous"
            KeyEvent.KEYCODE_PAGE_DOWN -> "next"
            KeyEvent.KEYCODE_C -> if (event.isCtrlPressed) "copy" else null
            KeyEvent.KEYCODE_V -> if (event.isCtrlPressed) "paste" else null
            KeyEvent.KEYCODE_Z -> if (event.isCtrlPressed) "undo" else null
            else -> null
        }
        return checked(source) {
            if (event.isAltPressed || event.isMetaPressed ||
                (event.isCtrlPressed && name !in listOf("copy", "paste", "undo"))) false
            else if (name != null) {
                val shift = event.isShiftPressed && name in listOf("left", "right", "up", "down", "tab")
                it.key(if (shift) "shift" + name.replaceFirstChar { c -> c.uppercase() } else name)
            } else {
                val cp = event.unicodeChar
                cp > 0 && Character.isValidCodePoint(cp) && it.commit(String(Character.toChars(cp)))
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        if (keyCode == KeyEvent.KEYCODE_BACK || !armed) super.onKeyDown(keyCode, event)
        else handle(edit, event)

    override fun onCreateInputConnection(out: EditorInfo): InputConnection? {
        if (!armed) return null
        edit?.close()
        val source = Composition(transmit)
        edit = source
        out.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        out.imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_NONE
        out.initialSelStart = 0
        out.initialSelEnd = 0
        return object : BaseInputConnection(this, true) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int) =
                checked(source) { it.commit(text?.toString().orEmpty()) }
            override fun setComposingText(text: CharSequence?, newCursorPosition: Int) =
                checked(source) { it.compose(text?.toString().orEmpty()) }
            override fun finishComposingText() = checked(source) { it.finish() }
            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int) =
                checked(source) { it.erase(beforeLength, afterLength) }
            override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int) =
                deleteSurroundingText(beforeLength, afterLength)
            override fun performEditorAction(actionCode: Int) = checked(source) { it.key("enter") }
            override fun sendKeyEvent(event: KeyEvent) = handle(source, event)
            override fun commitCorrection(correctionInfo: android.view.inputmethod.CorrectionInfo?) =
                checked(source) { false }
            override fun closeConnection() {
                if (source === edit) stop() else source.close()
                super.closeConnection()
            }
        }
    }
}
