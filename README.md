# LomaVPN

LomaVPN is an Android VPN/DNS-filtering app project built with Kotlin and Jetpack Compose.

## Current network behavior

The current implementation creates an Android TUN interface and handles IPv4 UDP DNS requests on port 53. It supports DNS filtering and forwarding through DNS-over-HTTPS (DoH) or protected UDP DNS.

**This version is not yet a full internet VPN tunnel.** It does not currently connect to a remote VPN gateway that carries all internet traffic. Android's VPN interface requires a packet-processing tunnel to a remote gateway for full VPN functionality.

The app also cannot create mobile data or internet access by itself. A user still needs an active internet connection and a reachable VPN server/service. The project can be used with legitimate free or self-hosted VPN services, subject to their terms and the mobile carrier's plan.

## Security behavior

- DoH mode no longer silently falls back to unencrypted UDP DNS when DoH fails.
- DNS responses are checked for a matching transaction ID, response flag, opcode, and question count.
- UDP DNS responses are received from the configured DNS endpoint using a connected socket.

## Build an APK with GitHub Actions

1. Open the repository's **Actions** tab.
2. Select **Build Android APK**.
3. Tap **Run workflow** (or wait for a push to relevant source files).
4. Open the completed run.
5. In **Artifacts**, download **LomaVPN-debug-apk**.
6. Extract the downloaded artifact ZIP to get the debug APK.

The debug APK is for testing. It is not a signed Play Store release.

## Android project

- Language: Kotlin
- UI: Jetpack Compose
- Min SDK: 24
- App module: `app`
