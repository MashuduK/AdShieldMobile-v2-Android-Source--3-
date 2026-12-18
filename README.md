# AdShield Mobile 2.0 — Android source

A Kotlin Android starter project that uses Android `VpnService` to apply DNS filtering to selected installed apps. No root access is required.

## Build and install
1. Install Android Studio and Android SDK 35.
2. Open this project folder in Android Studio.
3. Allow Gradle sync to complete.
4. Connect an Android phone with USB debugging enabled.
5. Select the `app` run configuration and press Run.
6. Open AdShield, select the installed video apps and browsers shown, then tap **Enable protection**.
7. Approve Android's VPN permission prompt.

## App selection
The app discovers launchable apps and displays likely short-drama apps and common browsers when installed. Only checked apps are routed through AdShield. Detection is based on visible app labels, not hard-coded package IDs. If an app is not shown, this prototype does not yet offer manual package selection.

## Current filtering
- Local Android VPN interface.
- IPv4 UDP DNS queries to the VPN's local DNS address.
- Known third-party advertising and tracking domain blocklist.
- Non-blocked DNS requests forwarded to Cloudflare DNS (1.1.1.1).
- Basic blocked/allowed DNS counters.

## Important limitations — prototype only
This is not yet a production-ready ad blocker and has not been compiled or tested on a physical device.
- IPv4 UDP DNS only; no TCP DNS, IPv6 DNS, DNS-over-HTTPS, DNS-over-TLS, or hard-coded IP filtering.
- Some apps use encrypted DNS or their own proxy and may bypass this filtering.
- Ads served from the same host or stream as the actual content cannot reliably be separated by DNS.
- This prototype does not inspect or decrypt HTTPS.
- A domain block can break login, playback, rewards, or other app features. Stop protection if an app stops working.
- Only selected apps use the VPN; all other apps bypass it. Android allows one active VPN at a time.
- The current list is intentionally conservative and should be expanded only after observing actual DNS requests and testing playback.

## Before public release
Add robust packet handling and tests, TCP/IPv6 support, encrypted DNS handling where technically and legally appropriate, user-editable rules, automatic list updates, privacy disclosures, battery/network testing, crash recovery, and a proper app-selection/search screen. Review Android foreground-service and app-distribution policies.
