<div align="center">

<img src="docs/logo.svg" width="96" alt="Fonte logo">

# Fonte

**The small, hardened app updater for Android and GrapheneOS.**<br>
Installs and updates apps straight from GitHub, GitLab, Codeberg and F-Droid. An open-source
alternative to Obtainium: no trackers, no native code, no Google Play Services.

[![Android 15+](https://img.shields.io/badge/Android-15%2B-3DDC84?logo=android&logoColor=white)](#build)
[![GrapheneOS](https://img.shields.io/badge/GrapheneOS-ready-1B6E7A)](#security-and-hardening)
[![Release](https://img.shields.io/github/v/release/Turtlecute33/Fonte?include_prereleases&color=1B6E7A)](https://github.com/Turtlecute33/Fonte/releases)
[![License: GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-blue)](LICENSE)

<img src="docs/banner.png" width="100%" alt="Fonte for Android: app details, the app list with two updates, and the add sheet in dark mode">

[Download](#download) · [How it works](#how-it-works) · [Fonte vs Obtainium](#fonte-vs-obtainium) ·
[Add button](#add-button) · [Security](#security-and-hardening) · [Privacy](#privacy)

</div>

## Why Fonte

Many good Android apps are not in an app store. Their developers publish the APK on GitHub, GitLab,
Codeberg or an F-Droid repo. If you install such an app by hand, you must also look for each new
release by hand, and an app that stays old keeps its security bugs.

An app updater solves this. But it is one of the most sensitive apps on a phone: it downloads code
from the internet and installs it, also in the background. I made Fonte because I wanted that app
to be:

- **Small**: about 6,300 lines of Kotlin and a 2.5 MB APK (estimates). You can read all of it.
- **Strict**: each APK must pass the [checks](#security-and-hardening) before the install.
- **Hardened**: no native code, no WebView, no dynamic code loading. It is made for GrapheneOS.
- **Private**: no account and no analytics. It connects only to the sources in your list and to
  the hosts where they put their APKs.

*Fonte* is the Italian word for *source*.

## How it works

1. **Add an app.** Paste or share the link to its repository or its F-Droid page, or tap a
   [Get it on Fonte](#add-button) button.
2. **Fonte finds the latest release** and picks the APK for the processor of your phone.
3. **Fonte checks the APK**: the digest that the source publishes, the package name and the
   signing certificate.
4. **Fonte installs the app and keeps it up to date.** A check runs every 3, 6, 12 or 24 hours.
   Apps that Fonte installed update silently in the background.

## Fonte vs Obtainium

Obtainium is the usual tool for this task, and it can do more. Fonte does less, with less code
between the internet and the package installer.

| | Fonte | Obtainium |
| --- | --- | --- |
| Made with | Kotlin and Jetpack Compose, platform APIs | Flutter (Dart) |
| APK size (arm64) | about 2.5 MB | about 33 MB |
| Native code | None | The Flutter engine and the compiled app |
| WebView | None | A WebView library (`webview_flutter`) |
| Libraries | AndroidX, Compose and Kotlin coroutines only | 47 direct packages |
| Install method | The Android package installer only | The package installer, or Shizuku |
| Sources | GitHub, GitLab, Codeberg, Forgejo, Gitea, F-Droid, IzzyOnDroid, other F-Droid repos | These, and many more: APKPure, Uptodown, direct APK links, HTML pages |
| Android | 15 and later | 8 and later |

<sub>Obtainium data: version 1.7.6, its `pubspec.yaml` and its release files. The sizes are
estimates.</sub>

Fonte also pins the signing certificate of each app, checks the digest that the source publishes,
and checks the signed index of each F-Droid repo. See
[Security and hardening](#security-and-hardening).

**Use Obtainium** if you need a source that Fonte does not have, an Android version before 15, or
Shizuku. **To move to Fonte**, import your Obtainium export. A "Get it on Obtainium" button also
opens in Fonte.

## Add button

Do you publish an Android app? Put this button on your website or in your README. A visitor with
Fonte taps it, sees your source, and taps Add.

<a href="https://fonte.turtlecute.org/add/#https://github.com/Turtlecute33/Fonte"><img src="docs/badge/get-it-on-fonte.svg" alt="Get it on Fonte" height="80"></a>

1. Open the [link maker](https://fonte.turtlecute.org/add/) and paste the link to your
   repository, or write the link by hand: `https://fonte.turtlecute.org/add/#` and then your
   link.
2. Copy the code into your page:

   ```html
   <a href="https://fonte.turtlecute.org/add/#github.com/owner/repo"><img src="https://fonte.turtlecute.org/badge/get-it-on-fonte.svg" alt="Get it on Fonte" height="80"></a>
   ```

3. Open your page on a phone with Fonte, and tap the button.

Where a custom scheme is permitted, `fonte://add/https://github.com/owner/repo` opens Fonte
directly. A link can also turn on pre-releases and set the APK name filter. A "Get it on Obtainium"
button (`obtainium://add/…`, `obtainium://app/…`) opens in Fonte with no change. The full format,
the badge files and the rules are in [docs/add-link.md](docs/add-link.md).

## Features

- **Sources**: GitHub (also private repositories, with a token), GitLab (also self-hosted),
  Codeberg, Forgejo, Gitea, F-Droid, IzzyOnDroid and other F-Droid repos.
- **The right APK**: the build for your processor. A name filter and pre-releases are optional.
- **Background updates**: a check every 3, 6, 12 or 24 hours. Apps that Fonte installed update
  silently, by default only on an unmetered network such as Wi-Fi.
- **Fast checks**: all apps at the same time, with HTTP/3 and HTTP/2.
- **Updates itself**: Fonte is always in its own list.
- **Import and export**: your Obtainium export, and Fonte's own list with the pinned certificates.
- **Material 3 Expressive**: your wallpaper colours, light and dark.

## Security and hardening

Fonte is made for GrapheneOS. It runs with "Restrict dynamic code loading" (memory and storage) on.

| Risk | What Fonte does |
| --- | --- |
| A changed APK | The APK must match the SHA-256 digest that the source publishes, when there is one, and the signing certificate that Fonte pinned at the first install. |
| A hacked F-Droid server | Fonte checks the signed index of the repo: at a first install from F-Droid or IzzyOnDroid, and at each check of another F-Droid repo. |
| An attacker on the network | HTTPS only, also after redirects. Only system CAs: a CA that you or an admin add is not trusted. |
| A memory bug | No native code, no WebView, no dynamic code loading. Memory tagging (MTE) in sync mode, where the system has it on. |
| Another app on the phone | Other apps cannot draw over the Install and Remove buttons. Other installers need your consent to update an app whose first install came from Fonte. |
| A hostile web link | An add link only fills the add sheet. Fonte adds nothing until you tap Add. |
| A leaked GitHub token | The token is optional. It is encrypted with an Android Keystore key (StrongBox when available) and goes only to api.github.com. |

One limit: at a first install from GitHub, GitLab, Codeberg or Forgejo, nothing vouches for the
certificate, so Fonte trusts the first APK. The app page shows the certificate: compare it with
the one that the developer publishes.

## Privacy

Fonte has no account, no analytics, no crash reporting, no Google Play Services and no third-party
SDK. The app connects to no server of its developer.

- **Who sees your checks**: only the sources in your list, and the hosts where their releases put
  an APK. They see your IP address and the app that you check. With a GitHub token, GitHub links
  the checks to your account.
- **What Fonte sends**: no cookies, and a User-Agent with no device data. It sends back the ETag
  of the last answer, so a source can see that two checks come from the same phone.
- **What stays on the phone**: the app list and the settings. They are not in a cloud backup or a
  device transfer.
- **Clipboard and notifications**: Fonte reads the clipboard only when you tap Paste, and its
  notifications do not show on a locked phone.

## Download

Get the APK from [Releases](https://github.com/Turtlecute33/Fonte/releases) or from
[Zapstore](https://zapstore.dev/apps/app.fonte).
Report problems in [Issues](https://github.com/Turtlecute33/Fonte/issues).

Before you install, check the signing certificate. Its SHA-256 fingerprint is:

```text
cc154a2b16d1b2021f233724054934162bf2980e161672640a6e0f388c36ffa4
```

Compare it with the output of `apksigner verify --print-certs <file>.apk`, or use AppVerifier.
Do not install an APK with a different certificate.

After the first start, allow Fonte to install apps when Android asks. After that, Fonte updates
itself.

## Build

Requirements: JDK 21 and the Android SDK with platform 37. The pinned dependency checksums are for
macOS: on Linux or Windows, Gradle stops at the `aapt2` file of that system.

```sh
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./gradlew :app:assembleDebug :app:testDebugUnitTest
```

Release builds are signed with the key that `scripts/make-release-key.sh` makes; without it,
`assembleRelease` makes an unsigned APK. The release APK is about 2.5 MB.

## License

Fonte is free software under the [GNU General Public License v3.0](LICENSE). It uses AndroidX,
Jetpack Compose and Kotlin coroutines (Apache-2.0), and Material Symbols icons (Apache-2.0).

---

<sub>Fonte is an independent project. It is not affiliated with Obtainium, F-Droid, IzzyOnDroid,
the Guardian Project, GitHub, GitLab or Codeberg. More open-source apps by Turtlecute:
<a href="https://apps.turtlecute.org">apps.turtlecute.org</a>.</sub>
