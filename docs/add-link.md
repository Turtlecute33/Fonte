# Add links: a button that adds your app to Fonte

An add link opens Fonte with your app in the *Add app* sheet. The user sees the source, taps **Add**,
and Fonte installs your releases and keeps them up to date. Put the link behind a button on your
website or in your README.

<a href="https://fonte.turtlecute.org/add/#https://github.com/Turtlecute33/Fonte"><img src="badge/get-it-on-fonte.svg" alt="Get it on Fonte" height="80"></a>
<a href="https://fonte.turtlecute.org/add/#https://github.com/Turtlecute33/Fonte"><img src="badge/get-it-on-fonte-light.svg" alt="Get it on Fonte" height="80"></a>

## Quick guide

1. Open <https://fonte.turtlecute.org/add/> and paste the link to your app. The page makes
   the link and the code.
2. Copy the HTML or the Markdown into your README or website.
3. Open your page on a phone with Fonte and tap the button. Fonte opens with your link.

To write the code by hand, put the link to your repository after the `#`:

```html
<a href="https://fonte.turtlecute.org/add/#github.com/owner/repo"><img src="https://fonte.turtlecute.org/badge/get-it-on-fonte.svg" alt="Get it on Fonte" height="80"></a>
```

```markdown
[![Get it on Fonte](https://fonte.turtlecute.org/badge/get-it-on-fonte.svg)](https://fonte.turtlecute.org/add/#https://github.com/owner/repo)
```

Use the HTML form in a README: it sets the height of the badge. A height of 80 puts the badge in line
with the "Get it on" badges of F-Droid, GitHub and Obtainium.

## The format

| Link | Use |
|---|---|
| `fonte://add/<link>` | The app link. Android opens Fonte directly. |
| `https://fonte.turtlecute.org/add/#<link>` | The web link. Its page opens the app link. |

GitHub, GitLab and most forums remove a link with a scheme that is not `https`. Thus use the web link
there. Use the app link where a custom scheme is permitted, for example on your own website.

`<link>` is each link that the *Add app* sheet reads:

- a repository on GitHub, GitLab, Codeberg, or a Forgejo, Gitea or GitLab host of your own:
  `https://github.com/owner/repo`;
- an app page on F-Droid or IzzyOnDroid: `https://f-droid.org/packages/org.example.app/`;
- an F-Droid repo link with its fingerprint, and the package name after `#`:
  `https://example.org/fdroid/repo?fingerprint=<64 hex digits>#org.example.app`.

You can write `<link>` as it is, or percent-encode it (`encodeURIComponent`).

### Options

Add the options as a query after the link. They set the two options of the *Add app* sheet.

| Option | Effect |
|---|---|
| `prerelease=1` | *Include pre-releases* is on. Use it for a button of your beta channel. |
| `filter=<regex>` | The APK name filter: a regular expression that the name of the APK must match. With `!` in front, the name must not match. Use it when a release has more than one app or more than one build. Fonte selects the build for the processor of the phone without a filter. |

Percent-encode the value of `filter`. A `+` is not a space. Parameters that are not options of Fonte
stay with the link.

```text
fonte://add/https://github.com/owner/repo?prerelease=1
fonte://add/https%3A%2F%2Fgithub.com%2Fowner%2Frepo?prerelease=1&filter=-fdroid%5C.apk%24
https://fonte.turtlecute.org/add/#https%3A%2F%2Fgithub.com%2Fowner%2Frepo?filter=!debug
```

Fonte reads at most 16,384 characters of a link, and the filter can have 200 characters.

## What the user sees

1. The user taps your button. With the web link, the page shows the source and opens Fonte. When
   the browser does not open Fonte automatically, the page has an **Open in Fonte** button. When Fonte
   is not installed, the page has a link to get it.
2. Fonte opens the *Add app* sheet with your link and your options. All of them show, and the user
   can change them. A notice tells the user that the link comes from outside Fonte, and to add the
   app only if they trust its developer. Below the link, Fonte shows the source that it reads from
   the link, for example `GitHub · owner/repo`. The **Add** button is off for one second.
3. The user taps **Add**. Fonte reads your latest release and adds the app to the list. A wrong link
   shows its error in the sheet.
4. The user taps **Install**.

When the app is in the list already, Fonte opens the page of that app.

## Obtainium links

Fonte also opens the links of Obtainium. A "Get it on Obtainium" button thus works with Fonte with no
change. When the two apps are installed, Android asks the user which one opens the link.

| Link | What Fonte reads |
|---|---|
| `obtainium://add/<link>` and `obtainium://add?url=<link>` | The link. |
| `obtainium://app/<json>` and `obtainium://app?url=<json>` | From the app configuration: `url`, and from `additionalSettings` the fields `includePrereleases`, `apkFilterRegEx` and `invertAPKFilter`. |
| `obtainium://apps/<json list>` | The first app of the list. Fonte adds one app for each link, and says so. For a list, use *Import* in Fonte. |
| `https://apps.obtainium.imranr.dev/redirect?r=<link>` | The link in it, when the user pastes or shares this address into Fonte. In a browser, the page opens the `obtainium://` link, and Fonte reads that. |

Fonte does not read the name, the package name, the signing certificates and the other settings of an
Obtainium link. When the configuration is for a source that Fonte does not read (for example
APKMirror or an HTML page), the sheet says so. `obtainium://open` is not supported.

## Security

- A link only fills the *Add app* sheet. Fonte adds nothing and installs nothing until the user taps.
  Fonte sends no request for a link before that tap.
- Each web page can send a link, so Fonte trusts nothing in it. It reads only the text of the link,
  and the same checks as for a pasted link apply: https only, no port, no user name, no local file.
- A link cannot set the name of the app and cannot pin a certificate. The user sees the real source:
  below the link, the sheet shows what Fonte reads from it (the host, and the owner and the name of
  the repository). A long link, or a link with the name of another project in its path, cannot hide it.
- The sheet tells the user that the link comes from outside Fonte, what the risk is, and that Fonte
  will connect to the host of the source at each check. For a host that Fonte does not know, the
  sheet says that Fonte will ask that host which software it runs.
- The **Add** button is off for one second after a link opens the sheet. A page that asks for two
  fast taps thus cannot make the second tap add the app.
- Fonte refuses a link or a filter with characters that do not show (control characters, direction
  marks, characters of no width). The web page refuses them too.
- Other apps cannot draw over Fonte, so they cannot cover the sheet.
- A start of Fonte from the list of recent apps does not open an old link again.
- The web page does not open Fonte when another page shows it in a frame.
- The checks of an install do not change: the digest of the source, the package name, and the pinned
  signing certificate (README, Security).

## Privacy

- The page at `fonte.turtlecute.org/add/` is three static files from this repository
  (`docs/add/`). It has no analytics and no cookies, and it loads nothing from another host. A
  content security policy in the page enforces that.
- The link of your app is after the `#`. A browser does not send that part to the server.
- The badge in the code above loads from `fonte.turtlecute.org` (GitHub Pages). To make no request
  to that host from your page, copy the badge file into your repository and point `src` at your copy.
- You can also host the page: copy `docs/add/` and `docs/badge/`. Fonte then opens from your copy,
  but it reads a pasted or shared web link only for the address above.

## The badge

| File | Use |
|---|---|
| [`badge/get-it-on-fonte.svg`](badge/get-it-on-fonte.svg) | Dark. For light and dark pages. |
| [`badge/get-it-on-fonte-light.svg`](badge/get-it-on-fonte-light.svg) | Light. For dark pages. |
| [`badge/get-it-on-fonte.png`](badge/get-it-on-fonte.png), [`badge/get-it-on-fonte-light.png`](badge/get-it-on-fonte-light.png) | 1040 × 500 pixels, for a place that shows no SVG. |

The badge has the clear space of the other "Get it on" badges around it (a canvas height of 250 for a
badge height of 168). Do not change its colours or its proportions, and do not put other text in it.
You can use the badge for an app that Fonte can add. The text is drawn with Roboto (SIL Open Font
License 1.1) as outlines, so the file needs no font.

## Problems

- **The button does nothing in a README.** The code has the app link (`fonte://…`). Use the web link.
- **The page shows, but Fonte does not open.** Tap **Open in Fonte**. Some browsers open an app only
  after a tap. If the button does nothing, Fonte is not installed, or its version is older than 0.1.23.
- **Fonte opens, but Add shows an error.** Paste the same link into the *Add app* sheet: the error
  tells the cause. Fonte must find a release with an APK for the phone.
- **Fonte selects the wrong APK.** Add a `filter`.
