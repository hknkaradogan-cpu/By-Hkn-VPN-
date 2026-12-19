# Hkn VPN

This repository builds an Android WireGuard VPN client APK using GitHub Actions.

## Build
1. Open the **Actions** tab.
2. Select **Build Android APK**.
3. Tap **Run workflow** (or wait for the push-triggered run).
4. When the run finishes successfully, open it and download the **Hkn-VPN-Android-Client** artifact.

## Important
This APK is a VPN client, not a VPN server network. A working connection requires a valid WireGuard configuration supplied by a VPN provider or a server you control. This repository does not include free global VPN servers or server credentials. Do not share private keys or configuration files publicly.

The build uses the official WireGuard Android client source. It is not a separately branded Hkn VPN service.
