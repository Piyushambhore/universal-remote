# Universal Remote 0.7.7 candidate

This branch is for review. It does not change the Store package or live site.

## Use the candidate

Join the same private Wi-Fi. Select the phone app on the computer. Select Pair.
Scan the code. Type the six digits from the phone. Select Approve this phone.
Press Escape or select Disconnect to revoke control. Use a fresh code after a disconnect.
Browser pairing still requires a trusted server certificate. Never skip a trust warning.
Use Network and identity to check the selected adapter. Private IPv4 only.
The network filter uses adapter types and names. It cannot identify every virtual adapter.
Check the selected network before you pair. The app does not scan the LAN.

## Repeat the checks

- Run `dotnet run --project Tests -c Release`. The rate test advances a synthetic clock for 900 seconds.
- Run `dotnet run --project Tests -c Release -- --profile` for parser allocation, CPU, memory and loopback latency. This is a synthetic benchmark.
- Run `dotnet run --project Host -c Release -- --ui-test` for synthetic desktop states. No input is sent.
- Run `npm ci --ignore-scripts` and `npm test -- --workers=1` with Playwright Chromium and WebKit installed.
- Use Gradle 9.2 and JDK 17. Run `gradle -p android testDebugUnitTest lintDebug assembleDebug`.

## Before release

Verify both installers and upgrades in clean virtual machines. Build and test the Swift adapter on macOS.
Verify the desktop lock state on each supported OS build. The Mac lock indicator depends on the session dictionary.
Check actual sleep, wake, fast user switch, VPN and hotspot changes, 15-minute expiry,
simultaneous requests, loss and reconnect. Confirm that input stops and a new session needs approval.
Check clicks and key release in a disposable editor. Test screen readers, DPI, large text and rotation.
Test Android and iPhone with Windows and macOS. Browser emulation is not device validation.
Keep all pairing material and device details out of recordings.
