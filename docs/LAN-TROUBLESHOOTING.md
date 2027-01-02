# LAN connection troubleshooting

Use this checklist when Universal Remote cannot discover or connect to your own computer over a private local network.

## Check connectivity

1. Keep the computer awake and open the Universal Remote host.
2. Connect the phone and computer to the same trusted local network. Guest Wi-Fi or client isolation can prevent devices from communicating even when they share a network name.
3. If the computer changed networks or its local address changed, start a fresh pairing session using the host's current connection details.
4. If Windows Firewall blocks the host, review its application permissions for your trusted private network. Do not disable the firewall or expose the host to the public internet.
5. Confirm that you approve the pairing on the computer. If a session has ended, use the pairing or reconnection flow provided by your installed version.

## Connection drops during use

- Check that the computer has not gone to sleep or lost its network connection.
- Move both devices closer to the router, if the signal is weak.
- Retry with the host and phone app in the foreground to help isolate background-related issues.
- Test one change at a time. Do not assume a successful connection proves that keyboard, pointer, and screen-streaming controls all work.

## Report a problem

Include the host and Android app versions, operating systems, whether both devices were on the same local network, the exact error message, and steps to reproduce the problem. Redact private IP addresses, pairing keys, QR codes and credentials from screenshots or logs.

This checklist describes the local-network workflow, not an internet relay or a guarantee of background operation. See [setup](../SETUP.md) and the [release notes](../RELEASE.md) for version-specific behavior.
