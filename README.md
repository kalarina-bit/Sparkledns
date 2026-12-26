<p align="center">
  <img src="assets/icon-rounded.png" width="104" alt="Skysparkle DNS icon">
</p>

<h1 align="center">Skysparkle DNS: Private DoH</h1>

<p align="center">
  <b>Encrypted DNS over HTTPS, tracker blocklists, live query log and per-app rules</b><br>
  <sub>Only DNS goes through the app — the rest of your traffic stays on your normal connection. For Android, Windows and Linux.</sub>
</p>

<p align="center">
  <a href="https://github.com/kalarina-bit/Sparkledns/releases/latest"><img src="assets/badges/release.svg" alt="Latest release"></a>
  <a href="LICENSE"><img src="assets/badges/license.svg" alt="License: GPL-3.0"></a>
</p>

<p align="center">
  <a href="https://alata.skysparkle.cc/g/skysparkle-dns-private-doh"><img src="assets/badge_alata.png" height="60" alt="Get it on Alata"></a>
</p>

<p align="center">
  <img src="assets/screenshots/1-private-dns.png" width="160" alt="Private DNS in one tap">
  <img src="assets/screenshots/2-stuck-in-amber.png" width="160" alt="Trackers get stuck in amber">
  <img src="assets/screenshots/3-see-which-list.png" width="160" alt="See which list blocked it">
  <img src="assets/screenshots/4-always-allowed.png" width="160" alt="Allow what you need">
</p>

## Install

Since version 1.5.0 the app opens only when it was installed through the [Alata](https://alata.skysparkle.cc) store:

1. Install Alata from [alata.skysparkle.cc](https://alata.skysparkle.cc).
2. Open [Skysparkle DNS in Alata](https://alata.skysparkle.cc/g/skysparkle-dns-private-doh) and install it.

A copy from F-Droid, Google Play, GitHub or a sideloaded APK shows a page that asks you to install the app from Alata. The app asks Alata on the same phone; without a network, a copy that was confirmed before still opens. Debug builds skip the check.

## Features

- **Encrypted DNS in one tap** — DoH (RFC 8484) to the server you choose, from the app or a Quick Settings tile. No root.
- **Server test** — protocol and latency of each server; switch while connected.
- **Trackers in amber** — the latest blocked domains get stuck in the stone on the home screen, which is also the switch.
- **Blocklists** — your own domains plus hosts/domain/AdBlock lists by URL (HaGeZi Pro, Pro++, TIF), auto-updated, Wi-Fi only if you like.
- **Always allowed** — domains no list can block, subdomains included.
- **Pause** — stop blocking for 5, 15 or 60 minutes; DNS stays encrypted and blocking comes back by itself.
- **Backup server** — answers when the main one fails or stays silent. Off until you choose one.
- **Live query log** — which list blocked a request, filters, one-tap blocking, 24-hour and 7-day charts. Stays on your device.
- **Per-app DNS** — chosen apps bypass the tunnel.
- **Light and dark** — follows the system or your choice.
- **Private by design** — no analytics, no ads, no Google Play Services.

## Windows and Linux

The desktop app lives in its own repository: **[kalarina-bit/skysparkle-desktop](https://github.com/kalarina-bit/skysparkle-desktop)**.

<p align="center">
  <a href="https://github.com/kalarina-bit/skysparkle-desktop/releases/latest"><img src="assets/badge_windows.png" height="52" alt="Download for Windows"></a>
  <a href="https://github.com/kalarina-bit/skysparkle-desktop/releases/latest"><img src="assets/badge_linux.png" height="52" alt="Download for Linux"></a>
</p>

## How it works on Android

Skysparkle DNS uses Android's VPN interface to create a **local** tunnel that captures DNS traffic only. It is not a VPN service: there is no remote server and your IP address does not change.

## Verify the APK

Every official APK is signed with the same key:

```sh
apksigner verify --print-certs SkysparkleDNS-v<version>.apk
```

```
42:F6:30:63:4B:D0:F8:7F:49:17:85:A8:84:87:70:E4:45:96:7B:36:F1:02:8E:FD:16:F8:F9:52:01:27:3A:29
```

On Android, use [AppVerifier](https://github.com/soupslurpr/AppVerifier) with app ID `cc.skysparkle.sparkledns`.

## Build

JDK 17+ and Android SDK 37:

```sh
./gradlew assembleRelease
```

<details>
<summary>Releasing</summary>

1. Bump `versionName` and `versionCode` in `app/build.gradle.kts` (`versionCode = major * 10000 + minor * 100 + patch`).
2. Add `fastlane/metadata/android/<locale>/changelogs/<versionCode>.txt`.
3. Tag the commit as `v<versionName>` (e.g. `v1.0.9`) and upload the signed APK to Alata.

</details>

## Contributing

Bug reports, server and blocklist suggestions, translations and pull requests are welcome in the [issue tracker](https://github.com/kalarina-bit/Sparkledns/issues). Please read [CONTRIBUTING.md](CONTRIBUTING.md) first.

## Sponsor

<a href="https://skysparkle.cc"><picture><source media="(prefers-color-scheme: dark)" srcset="assets/skysparkle-dark.svg"><img src="assets/skysparkle.svg" width="20" alt=""></picture></a> Sponsored by **[Skysparkle](https://skysparkle.cc)** — independent encrypted DNS from Lithuania and the app's default server. Help keep the servers running: [support Skysparkle](https://buy.stripe.com/00wcN48ak8ZHgdIghof7i00).

## License

[GPL-3.0-only](LICENSE)
