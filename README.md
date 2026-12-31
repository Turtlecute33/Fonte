<div align="center">

<img src="docs/logo.svg" width="96" alt="Fonte logo">

# Fonte

**Open-source app updater for Android.**<br>
Installs and updates apps straight from their source. Fast, private and minimal. No trackers, no
Google Play Services.

[![Android 15+](https://img.shields.io/badge/Android-15%2B-3DDC84?logo=android&logoColor=white)](#build)
[![GrapheneOS](https://img.shields.io/badge/GrapheneOS-ready-1B6E7A)](#security)
[![Release](https://img.shields.io/github/v/release/Turtlecute33/Fonte?include_prereleases&color=1B6E7A)](https://github.com/Turtlecute33/Fonte/releases)
[![License: GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-blue)](LICENSE)

<img src="docs/banner.png" width="100%" alt="Fonte for Android: app details, the app list with two updates, and the add sheet in dark mode">

</div>

## About

Fonte keeps the apps that you install from outside an app store up to date. Give it a link to a
repository or an app page. Fonte finds the latest release, picks the APK for your phone, checks it
and installs it.

It is an alternative to Obtainium, with fewer features and a smaller attack surface, and it imports
your Obtainium list. Fonte has no native code, no WebView and no dynamic code loading. It is made to
run on GrapheneOS with "Restrict dynamic code loading" (memory and storage) on.

## Features

- **Sources**: GitHub (also private repositories, with a token), GitLab (also self-hosted),
  Codeberg, Forgejo and Gitea, F-Droid and IzzyOnDroid, and other F-Droid repos (for example the
  Guardian Project repo). Give the repo link with its fingerprint, then choose the app.
- **The right APK**: the build for your processor, an optional name filter (regex), and
  pre-releases if you want them.
- **Background updates**: a check every 3, 6, 12 or 24 hours. Apps that Fonte installed update
  silently while you do not use them. Apps that another store installed ask you once, through a
  notification. An app that is made for an old Android version (a low target SDK) asks at each
  update: this is a rule of Android. You choose when these installs occur: never, only on an unmetered network such as
  Wi-Fi (the default), or always. Tap the "Updated" notification to see the release notes.
- **Fast checks**: HTTP/3 and HTTP/2, all apps at the same time. GitHub, GitLab and F-Droid answer
  with an empty "not modified" reply when nothing changed.
- **Updates itself**: Fonte is always in its own list and updates like the other apps.
- **Share to add**: share a repository link from your browser to Fonte.
- **Add buttons**: a developer can put a "Get it on Fonte" button on a web page or in a README. A
  tap opens Fonte with the app in the add sheet. The links of Obtainium open in Fonte too. See
  [Add button](#add-button).
- **Import and export**: the Obtainium export (any version), and Fonte's own list with the pinned
  certificates.
- **Material 3 Expressive**: your wallpaper colours, light and dark.

## Security

Before Fonte installs an APK, the APK must:

- match the SHA-256 digest that the source publishes for the file, when there is one. GitHub
  publishes a digest for new release files. GitLab, Forgejo and older GitHub files have none: then
  the checks below decide. For other F-Droid repos, match the digest in the repo's signed index.
  Fonte checks that index with the fingerprint from the repo link at each check, and refuses a repo
  link with no fingerprint;
- be a valid, signed APK with native code (if any) for this device;
- keep the package name that the app had before;
- be signed with the pinned certificate. Fonte pins the certificate at the first install, or when
  it adopts an app that is installed already. At a first install from GitHub, GitLab, Codeberg or
  Forgejo, nothing vouches for that certificate: Fonte trusts the first APK. The app page shows the
  certificate, so that you can compare it with the one that the developer publishes. The pin
  protects only when the signing key is private. A key rotation (APK signature scheme v3) is
  followed. For a new key with no rotation, remove the app from Fonte with *Also uninstall the app*, then add
  it again;
- at the first install from F-Droid or IzzyOnDroid, be in the repo's signed index, unless an
  imported list gave the pinned certificate already. Fonte checks the index with the repo key that
  the F-Droid client also uses.

And also:

- **Update ownership** (Android 14): other installers need your consent to update an app whose
  first install came from Fonte. Android does not give this to an app that was installed before,
  also after Fonte updates it.
- **HTTPS only**, also after redirects. Only system CAs: a CA that you or an admin add is not
  trusted.
- **The GitHub token** is optional; private repositories need one. Fonte shows the steps to make a
  fine-grained token with read-only access and nothing more. It is encrypted with an Android
  Keystore key (StrongBox when available) and sent only to api.github.com, with each GitHub check and
  each download of a GitHub app: GitHub links them to your account. A redirect to another host drops it. The token
  screen blocks screenshots.
- **Release notes are plain text**. Fonte shows no HTML, and opens only https web pages.
- **Add links** (`fonte://add/…` and the links of Obtainium) only fill the add sheet. Each web page
  can send one, so Fonte reads only its text, and adds nothing until you tap Add. The sheet tells
  you that the link comes from outside, and shows the source that Fonte reads from it: check it. The
  Add button is off for one second, and a link with characters that do not show is refused. A link
  cannot set the name of an app and cannot pin a certificate.
- **Memory tagging** (MTE) in sync mode, when the system has it on, for example GrapheneOS on
  Pixel 8 and later. The stock Pixel system usually has it off.

## Privacy

- No analytics, no crash reporting, no Google Play Services, no third-party SDKs, no account.
- Fonte connects to the sources in your list, and its own GitHub repository is always in it. A
  GitLab, Forgejo or Gitea release can link its APK on a different host that the project selects.
  Fonte downloads the APK from that host, also in the background. The pinned certificate still
  protects the update. When you add a link to an unknown host, Fonte asks that host if it runs
  GitLab, Forgejo or Gitea. An import makes no probe, but Fonte checks each imported source at
  once and then at each interval. A list can name self-hosted GitLab and Forgejo hosts.
- Fonte also checks when you open it, if the last check is more than 30 minutes old (one hour for
  a GitHub app when you set no token, and for a gitlab.com app). This occurs with the background
  check off too.
- On Android 17, Fonte cannot connect to a source or an APK host in the phone's own local network:
  it does not ask for that permission.
- Hosts that Fonte connects to:
  - GitHub: `api.github.com`, `github.com`, and the download hosts after a redirect
    (`*.githubusercontent.com`, for example `release-assets.githubusercontent.com`).
  - `f-droid.org`, `apt.izzysoft.de`, `gitlab.com` and `codeberg.org`, when your list has an app
    from them.
  - Each self-hosted GitLab, Forgejo or Gitea host and each F-Droid repo that you add, and each
    host where their releases put an APK.
- For other F-Droid repos, each check reads `entry.jar` (a few KB). Fonte downloads the full
  index only when it changes (about 0.7 MB for the Guardian Project repo, an estimate), and sends
  no ETag to these repos.
- No cookies, no HTTP cache, and a User-Agent with no device data. Fonte sends back the ETag of
  the last answer of each source, so that a source with no change answers "not modified". A source
  can use the ETag to see that two checks come from the same phone.
- Fonte keeps connection data in its private storage, so that the first request after a restart
  is fast: the hosts that support HTTP/2 or HTTP/3, the alternative address that each host gave,
  and the phone's last local address. Like an ETag, a source can use it to see that two checks
  come from the same phone. This data is not in a backup.
- An add link from a web page makes no request until you tap Add. The page behind a "Get it on
  Fonte" button (`fonte.turtlecute.org/add/`, on GitHub Pages) is static, with no analytics
  and no cookies. Your browser connects to it; the app does not. The link of the app is after the
  `#`, and a browser does not send that part to the server.
- The clipboard is read only when you tap Paste, and when you save a GitHub token: if the
  clipboard holds the token, Fonte clears it.
- Notifications do not show on a locked phone that has a screen lock, and do not go to a watch or a
  car.
- No backups: the app list and settings stay out of cloud backup and device transfer.
- Fonte reads the installed version of each app in your list (Android permission "query all
  packages"). This information stays on the phone.
- Settings › Support has links to donate and to the developer on X and Nostr. They open in your
  browser. The app itself does not connect to these hosts.
- A small donation card shows when you open the app: first 7 days after the install, then at most
  once each 3 months. It sends no notification and makes no request.

## Download

Get the APK from [Releases](https://github.com/Turtlecute33/Fonte/releases).
Report problems in [Issues](https://github.com/Turtlecute33/Fonte/issues).

Before you install, check the signing certificate. Its SHA-256 fingerprint is:

```text
cc154a2b16d1b2021f233724054934162bf2980e161672640a6e0f388c36ffa4
```

Compare it with the output of `apksigner verify --print-certs <file>.apk`, or use AppVerifier.
Do not install an APK with a different certificate.

Google Play Protect can warn that Fonte is harmful. The probable cause is that Fonte installs and
updates other apps, also in the background, and that its signing key is new. If you see the
warning, compare the SHA-256 of your APK with the one in the release notes, and check the
certificate as above. If the two values are correct, the APK is the official one, and you can
select *Install anyway*.

After the first start, allow Fonte to install apps when Android asks.

On phones with Google certification, Android can refuse apps of developers that are not registered
with Google (developer verification). When you start the install and stay in Fonte, Fonte then opens
the system screen that tells the reason and what you can do. After a refused background update, the
app page shows the problem. GrapheneOS does not have this check.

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

## Build

Requirements: JDK 21 and the Android SDK with platform 37. The pinned dependency checksums are for
macOS: on Linux or Windows, Gradle stops at the `aapt2` file of that system.

```sh
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./gradlew :app:assembleDebug :app:testDebugUnitTest
```

Release builds are signed with the key that `scripts/make-release-key.sh` makes; without it,
`assembleRelease` makes an unsigned APK. The release APK is about 2.5 MB.

<details>
<summary><b>How Fonte finds updates</b></summary>

- **F-Droid and IzzyOnDroid**: the version code of the suggested version (with pre-releases on, the
  highest one). Fonte reads the small per-package API, not the multi-megabyte index. For apps with
  one build per ABI, a ranged request reads only the ZIP directory of each build, to find the
  build for this device before the download. The version codes of these builds have no common
  order: between the lowest and the highest code, the version name tells if there is an update.
  The per-package API has no signature, so Fonte
  trusts its HTTPS answer. The pinned certificate and the version code protect the APK: a hostile
  server can only hide updates. At a first install, it can offer an older version that a signed
  index lists.
- **Other F-Droid repos**: the signed index (v2). Fonte takes the highest version code with native
  code for this device (or none). A version in a release channel, such as Beta, counts only with
  pre-releases on. When the digest of the index in `entry.jar` is the same as at the last check,
  nothing changed. Repos with only the old index (v1) are not supported. Fonte does not keep the
  date of the index. Thus a hostile repo server can give an older signed index: it can hide
  updates, or offer an older version at a first install.
- **GitHub, GitLab, Codeberg, Forgejo and Gitea**: the 10 newest releases in one request. Fonte takes
  the newest one with an APK for this device. An older stable release with a higher version number
  wins over a newer stable release, when the two tags have the same form with two or more numbers
  (`v1.9.5` and `v2.0.1`): a fix of an older branch does not hide a newer version. Drafts are
  skipped, and pre-releases are skipped unless you turn them on. On GitHub, when all of them are
  pre-releases (for example the nightly builds of Brave), one more request reads the release that
  GitHub marks as latest. When all 10
  have no APK for the app (a repository with many products), one more request reads the 30 newest
  releases. On Codeberg, Forgejo and Gitea, the request asks for stable releases only, unless you
  turn pre-releases on.
- After Fonte installs an app, it remembers the release tag and the version code. The next checks
  compare the tags. A release that is certainly newer than the installed version name is also an
  update, because a recorded tag can be wrong. Before that, Fonte compares the version name with
  the tag.
- When a release has more than one APK for this device, a build for a car, a watch, a TV or an old
  device, or from a test channel, comes after the normal build. Fonte reads this from the file name.
  When the first APK has another package name than your app, Fonte tries the next one (three at most).
- If the downloaded APK has the version that is installed already, Fonte installs nothing and
  only remembers the release. Some projects do not raise the version code at each release: when the
  code is equal and the version name is certainly higher, Fonte installs the APK.

</details>

<details>
<summary><b>Project layout</b></summary>

- `app/src/main/kotlin/app/fonte/net`: HTTPS through the platform HttpEngine (Cronet).
- `app/src/main/kotlin/app/fonte/source`: link parser, sources, APK choice, version compare.
- `app/src/main/kotlin/app/fonte/install`: download, checks, install sessions, installed packages.
- `app/src/main/kotlin/app/fonte/work`: periodic job and notifications.
- `app/src/main/kotlin/app/fonte/transfer`: Obtainium and Fonte import and export, and the add links.
- `docs/add`, `docs/badge`: the web page behind an add button, and the badge.
- `app/src/main/kotlin/app/fonte/ui`: theme, shared components, navigation and screens.

</details>

<details>
<summary><b>Validation</b></summary>

Run the JVM tests, lint and the two builds:

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease
```

The tests cover the link parser, the add links, the APK choice, the version compare, the parsers of all
sources, the import formats, the store, the certificate pins, the install gates, the signatures
of the repo indexes, the redirect rule for the token and the GitHub limit. The index reader uses
the Android JSON reader, so the JVM tests do not cover it; the emulator steps below do.

On an Android 15 emulator, these steps were tested with real sources: add apps from each
source, first install, an update of an app that another installer owns, a silent update in
the background, the "tap to install" notification, and the Obtainium import. On an Android 17 emulator: add Tor
Browser from the Guardian Project repo, its first install, a background check with no change, and
a repo link with a wrong fingerprint (refused). To run the
background job at once:

```sh
adb shell cmd jobscheduler run -f app.fonte 1
```

</details>

## License

Fonte is free software under the [GNU General Public License v3.0](LICENSE). It uses AndroidX,
Jetpack Compose and Kotlin coroutines (Apache-2.0), and Material Symbols icons (Apache-2.0).

---

<sub>Fonte is an independent project. It is not affiliated with Obtainium, F-Droid, IzzyOnDroid,
the Guardian Project, GitHub, GitLab or Codeberg.</sub>
