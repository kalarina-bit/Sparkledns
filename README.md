<p align="center">
  <img src="assets/icon-rounded.png" width="104" alt="Skysparkle DNS icon">
</p>

<h1 align="center">Skysparkle DNS: Private DoH</h1>

<p align="center">
  <b>Encrypted DNS over HTTPS, tracker blocklists, live query log and per-app rules</b><br>
  <sub>Only DNS goes through the app — the rest of your traffic stays on your normal connection. For Android, Windows and Linux.</sub>
</p>

<p align="center">
  <a href="https://alata.skysparkle.cc/g/skysparkle-dns-private-doh"><img src="https://alata.skysparkle.cc/badge/skysparkle-dns-private-doh.svg?type=version" alt="Version on Alata"></a>
  <a href="https://alata.skysparkle.cc/g/skysparkle-dns-private-doh"><img src="https://alata.skysparkle.cc/badge/skysparkle-dns-private-doh.svg?type=downloads" alt="Downloads on Alata"></a>
  <a href="https://alata.skysparkle.cc/g/skysparkle-dns-private-doh"><img src="https://alata.skysparkle.cc/badge/skysparkle-dns-private-doh.svg?type=rating" alt="Rating on Alata"></a>
</p>

<p align="center">
  <a href="https://alata.skysparkle.cc/g/skysparkle-dns-private-doh"><img src="assets/badge_alata.png" height="52" align="middle" alt="Get it on Alata"></a>
  <a href="https://github.com/kalarina-bit/skysparkle-desktop/releases/latest"><img src="assets/badge_windows.png" height="35" align="middle" alt="Download for Windows"></a>
  <a href="https://github.com/kalarina-bit/skysparkle-desktop/releases/latest"><img src="assets/badge_linux.png" height="35" align="middle" alt="Download for Linux"></a>
</p>

<p align="center">
  <img src="assets/screenshots/1-private-dns.png" width="160" alt="Private DNS in one tap">
  <img src="assets/screenshots/2-stuck-in-amber.png" width="160" alt="Trackers get stuck in amber">
  <img src="assets/screenshots/3-see-which-list.png" width="160" alt="See which list blocked it">
  <img src="assets/screenshots/4-always-allowed.png" width="160" alt="Allow what you need">
</p>

## Install

Install [Alata](https://alata.skysparkle.cc), then open [Skysparkle DNS](https://alata.skysparkle.cc/g/skysparkle-dns-private-doh) in it.

Since version 1.5.0, copies from F-Droid, GitHub or a sideloaded APK open only a page that leads to Alata. The Google Play version will work without Alata.

## Features

- **Encrypted DNS in one tap** — DoH to the server you choose, from the app or a Quick Settings tile. No root.
- **Firewall** — cut chosen apps off the internet on Wi-Fi or mobile data; Shizuku or root keeps them blocked even while protection is off.
- **Blocklists** — your own domains plus hosts, domain and AdBlock lists by URL (HaGeZi Pro, Pro++, TIF), updated by themselves.
- **Trackers in amber** — the latest blocked domains get stuck in the stone on the home screen, which is also the switch.
- **Always allowed and pause** — domains no list can block, and a 5, 15 or 60-minute break from blocking.
- **Live query log** — which list blocked a request, one-tap blocking, 24-hour and 7-day charts. Stays on your device.
- **Servers** — test their speed, switch while connected, add a backup one. Chosen apps can bypass the tunnel.
- **Private by design** — no analytics, no ads, no Google Play Services.

## How it works

Skysparkle DNS uses Android's VPN interface to create a **local** tunnel that captures DNS traffic only. It is not a VPN service: there is no remote server and your IP address does not change.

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

<details>
<summary>Verify the APK</summary>

Every official APK is signed with the same key:

```sh
apksigner verify --print-certs SkysparkleDNS-v<version>.apk
```

```
42:F6:30:63:4B:D0:F8:7F:49:17:85:A8:84:87:70:E4:45:96:7B:36:F1:02:8E:FD:16:F8:F9:52:01:27:3A:29
```

On Android, use [AppVerifier](https://github.com/soupslurpr/AppVerifier) with app ID `cc.skysparkle.sparkledns`.

</details>

## Contributing

Bug reports, server and blocklist suggestions, translations and pull requests are welcome in the [issue tracker](https://github.com/kalarina-bit/Sparkledns/issues). Please read [CONTRIBUTING.md](CONTRIBUTING.md) first.

## Sponsor

<a href="https://skysparkle.cc"><picture><source media="(prefers-color-scheme: dark)" srcset="assets/skysparkle-dark.svg"><img src="assets/skysparkle.svg" width="20" alt=""></picture></a> Sponsored by **[Skysparkle](https://skysparkle.cc)** — independent encrypted DNS from Lithuania and the app's default server. Help keep the servers running: [support Skysparkle](https://buy.stripe.com/00wcN48ak8ZHgdIghof7i00).

## License

[GPL-3.0-only](LICENSE)
