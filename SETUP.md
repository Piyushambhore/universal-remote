# Universal Remote 0.5.0

Use your own unlocked computer and phone on trusted private Wi-Fi. Keep the host visible. The [public demo](https://universal-remote.pages.dev/) cannot pair. Only the local desktop host can control anything.

## Windows and Android quick start

1. On Windows x64, open the [release](https://github.com/Piyushambhore/universal-remote/releases/tag/v0.5.0). Download Universal-Remote-0.5.0-win-x64.msi and SHA256SUMS.txt. In PowerShell use `Get-FileHash .\Universal-Remote-0.5.0-win-x64.msi` and compare the full SHA-256 with that file. The MSI has no publisher signature. If security policy blocks it, stop. Do not bypass OS protections.
2. Double-click the MSI. It installs for the current user only. Open Start → Universal Remote. The host opens stopped. The installer does not start the host or change firewall or startup settings.
3. Check the certificate requirements below. If you do not have a trusted PFX, use the demo only. Never upload a PFX to a web page or send it to your phone.
4. Connect both devices to the same private subnet. In Universal Remote select the PC's Wi-Fi IPv4 address. Use Refresh addresses if needed. The default 127.0.0.1 accepts only local clients.
5. Enter the exact DNS name from the certificate. Select Choose certificate, select the local PFX, enter its password, then select Start pairing.
6. On Android, open Camera. Scan the QR within two minutes. Open the HTTPS link in Chrome. Check its host name and port 8443. If Chrome shows a warning, stop.
7. Optionally choose Chrome menu → Install app or Add to Home screen. Reopen the installed controller and enter the current 22-character key if needed. Install before requesting access.
8. Enter a phone label and tap Request access. Check that the desktop shows this label. Type the six digits displayed by the phone into the desktop window within 45 seconds. Select Trust for this session.
9. Focus a blank editor and try the touchpad and plain text. Only grant control when ready. Close private apps first.
10. Select Revoke and stop on the desktop or Disconnect on the phone. Minimizing or closing the host also ends access. To reconnect, enter the password, start pairing and approve a fresh code. A session lasts at most 15 minutes. Backgrounding the phone app ends its connection.

## All four routes

| Phone → computer | Desktop | Phone |
|---|---|---|
| Android → Windows | Install x64 MSI, open Start → Universal Remote | Chrome, follow steps 3–10 |
| iPhone → Windows | Install x64 MSI, open Start → Universal Remote | Use Safari for the QR. Select Share → Add to Home Screen before step 8. |
| Android → macOS | Mount the Apple silicon DMG and drag Universal Remote to Applications | Chrome, follow steps 3–10 |
| iPhone → macOS | Mount the Apple silicon DMG and drag Universal Remote to Applications | Use Safari for the QR. Select Share → Add to Home Screen before step 8. |

On Mac, open Universal Remote from Applications. Review System Settings → Privacy & Security → Accessibility and local network permission. Grant only the intended trusted app. Relaunch after approval. If access would cover the entire Terminal or a security warning blocks the app, stop. This build has only a local ad hoc integrity signature. It has no Developer ID signature or notarization. Respect Gatekeeper. Intel Macs need a reviewed local source build.

## Certificate requirements

A browser needs a trusted HTTPS identity to protect input and support secure installation. This is a real setup requirement. There is no public pairing relay and no automatic certificate issuer. Use an existing trusted, dedicated RSA server certificate (2048 bits or larger) with an exact DNS or IP Subject Alternative Name and a private key on the desktop. No wildcard or Common Name fallback.

Ask the network certificate administrator for a dedicated server identity with a chain already trusted by both devices. Confirm the DNS name resolves to the private address from both devices. A managed exact private IP SAN also works. If you already control a domain, DNS-01 issuance and local DNS are an option. Public certificates can disclose the name in transparency logs. Do not expose or forward ports. Do not install an unfamiliar root, accept a certificate warning, or transfer your private key.

If the server key and certificate already exist on the desktop, use your local certificate manager or run OpenSSL outside the checkout. Protect the export with a password. Keep the PFX readable only by the owner.

    openssl pkcs12 -export -inkey server.key -in server.crt -certfile chain.pem -out server.pfx

If a connection fails, check the subnet, name resolution, validity dates, chain, local-network permission and TCP 8443 access. Guest Wi-Fi may isolate clients. If network policy blocks access, consult the owner. Do not disable the firewall.

## Portable use and removal

- Windows portable ZIP: extract into a new directory. Open UniversalRemote.exe. For an old 0.1.0 portable folder, stop the older process first. Its files stay separate. No existing settings or tickets are imported.
- Windows MSI: close the window before upgrade. Remove using Settings → Apps → Installed apps → Universal Remote → Uninstall.
- Mac portable TAR.GZ: extract the app into a fresh folder. Open it only when trusted. To uninstall the DMG installation, close the app, revoke Accessibility permission and remove the app from Applications.
- Source builds: use the .NET 10 SDK. On Windows run `./windows/Package.ps1` with PowerShell 7 and Python 3. On Mac install Xcode command line tools and Python 3 and run `bash mac/build.sh`. Find outputs in dist.
- The phone uses a home-screen web app or a browser tab. Remove the icon to uninstall. There is no public app-store package.
