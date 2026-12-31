# Set up Lucky Remote Universal 0.1.0

Use your own computer and phone. Use a trusted private network. Keep the host terminal visible. Stop before you leave or lock the computer.

## Prepare HTTPS

1. Choose one active private IPv4 address on the desktop. Reserve it on your local network. The phone must be on the same subnet.
2. Use an existing trusted **RSA server certificate** with at least 2048 bits and a matching Subject Alternative Name (SAN). Use a dedicated lowercase DNS name that resolves directly to that private address on both devices. An exact IP SAN also works with existing managed trust.
3. If you already control a domain, one option is DNS-01 validation with a trusted issuer and local DNS for the chosen host name. Do not forward ports. Use a dedicated key. A public certificate can disclose the DNS name in transparency logs. Do not put a private IP into a public certificate request.
4. Obtain the PFX from your certificate provider or export your server key, certificate and intermediate chain with OpenSSL. Run this outside the project. Enter the export password at the prompt.

       openssl pkcs12 -export -inkey server.key -in server.crt -certfile chain.pem -out server.pfx

5. Keep the PFX readable only by the owner. Never copy it to the phone, repository or release folder. Confirm that the desktop and phone already trust the chain. The host checks the SAN and desktop trust. It refuses wildcard matching. Renew before expiry.
6. If you cannot arrange trust, use only the synthetic self-test. Do not install an unknown root, bypass warnings, weaken security policy or enable a tunnel. The app does not change the firewall. If TCP 8443 is blocked, stop and consult your network owner. Never allow public access.

## Windows x64

1. Compare the ZIP with SHA256SUMS.txt. Use PowerShell and run `Get-FileHash .\Lucky-Remote-Universal-0.1.0-win-x64.zip`.
2. Extract the ZIP into a new folder. Keep the files together. Use this folder as the portable installation. Optionally run `.\Install.ps1` from it to copy into a new per-user folder under LocalAppData. No administrator rights or Startup entries are needed.
3. Run `.\Lucky.exe --self-test` in a terminal. Expect PASS. This uses only a loopback fixture and a recording adapter.
4. Start Run.cmd or Lucky.exe as a normal user. If trust policy blocks the unsigned preview, build from reviewed source. Do not override a security prompt.
5. To uninstall, stop the host and remove the dedicated installation folder.

## macOS preview archive

1. Select the matching CPU archive. Check the SHA-256 with `shasum -a 256` and compare with SHA256SUMS.txt. If no matching build exists, use the source build.
2. Extract into a new directory. In Terminal, enter the extracted Lucky directory. Run `./Lucky --self-test`. Run `./Lucky` to start the host.
3. Follow the permission guidance below. If macOS blocks the unsigned download, use a reviewed local source build. Do not override Gatekeeper.

## macOS source build

1. Use a supported Mac with Xcode command line tools, Python 3 and .NET 10 SDK. From a reviewed checkout run `dotnet run --project Tests`, then `bash mac/build.sh`.
2. The script builds for the current architecture, checks the Swift library, runs a synthetic self-test and creates a tar.gz under dist. Extract the archive. Run `./Lucky` from the extracted Lucky directory.
3. Real input requires Accessibility permission. Review the app identity under System Settings → Privacy & Security → Accessibility. Authorize only the trusted host if acceptable. A terminal launch can attribute access to Terminal itself. If the scope is too broad, stop. Relaunch after approval. Revoke access after use.
4. There is no signed or notarized Mac installer in this preview. Respect Gatekeeper. Do not disable protections.

## Pair and install the controller

1. Enter the desktop IPv4 address. The default 127.0.0.1 works only from that desktop. Enter the certificate name, the PFX path and its password. Check the URL. Type START.
2. With your own phone, scan the QR within two minutes. Alternatively, open the exact HTTPS URL including :8443 and type the 22-character key. Never share the QR, URL fragment or number. If the QR wraps, enlarge the terminal or use the key.
3. Check the browser address and its certificate. Allow local network access only for this site if prompted. Enter a short device label. Tap Request access.
4. Verify the label and the requesting phone in person. Type the six digits from that phone into the desktop within 45 seconds. Press Q to reject. Approval grants all listed controls for this one session. Use Ctrl+C at any time to stop.
5. Focus a blank editor on the desktop. Swipe on the pad. Tap to click. Drag the scroll strip. Send plain text. Use media controls or open Calculator. Check the desktop name and remaining time on the phone.
6. Press Q in the host terminal to revoke, or tap Disconnect on the phone. The host exits after one session. Start it again for a new key. Switching apps on the phone ends the session. No background connection or automatic reconnect is supported.

| Phone → host | Desktop steps | Controller installation while the host is running |
|---|---|---|
| Android → Windows | Windows x64 | Chrome menu → Install app or Add to Home screen |
| iPhone → Windows | Windows x64 | Safari → Share → Add to Home Screen |
| Android → macOS | macOS source build | Chrome menu → Install app or Add to Home screen |
| iPhone → macOS | macOS source build | Safari → Share → Add to Home Screen |

Install before requesting access. Open the installed controller and enter the current key. Install options depend on browser and policy. The controller needs a live host. Use the browser tab if installation is unavailable. Remove the home-screen icon to uninstall.
