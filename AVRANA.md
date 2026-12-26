# Avrana Media TV

A branding-only fork of [Wholphin](https://github.com/damontecres/Wholphin) (GPL-2.0, by damontecres and
contributors). It behaves exactly like upstream Wholphin; only the name, launcher icon and TV banner differ.
Upstream's licence, credits and open-source licence screen are unchanged.

| | |
|---|---|
| Upstream base | `main` at `0c2b871a` (pre-release `v1.1.2-74`, Jellyfin 12 SDK); previously `v1.0.9` |
| Application ID | `net.avrana.media.tv` (installs alongside official Wholphin) |
| Build variant | `avranaRelease` (flavor `avrana`) |
| Self-updater | On, from this repository's releases (see Releases and updates) |
| Seerr / Discover | On, as in upstream's default build |

## What differs from upstream

All branding is a product flavor with its own source set, so upstream files are almost untouched:

- `app/build.gradle.kts`: the `avrana` flavor (application ID, leanback, updater off, Discover on).
- `app/src/avrana/`: manifest (drops `REQUEST_INSTALL_PACKAGES`), `strings_avrana.xml` (app name),
  `colors_avrana.xml` (icon background), launcher icons, and a plain PNG TV banner (`drawable-xhdpi/avrana_banner.png`,
  swapped in by the manifest because the Fire TV launcher falls back to the square icon for adaptive-icon banners).
- `app/src/main/.../WholphinApplication.kt`: the crash dialog uses `R.string.app_name` instead of the literal "Wholphin".
- Seerr sign-in with Jellyfin Quick Connect (`SeerrAuthMethod.JELLYFIN_QUICK_CONNECT`): Seerr starts a Quick Connect
  request, the app approves the code as its signed-in Jellyfin user, so no password is needed; it repeats this on
  each app start. Touches `SeerrApiClient.kt`, `SeerrServerRepository.kt`, `UserSwitchListener.kt`, the Seerr
  setup dialog files, `PreferenceUtils.kt`, and adds `AddSeerrServerQuickConnect.kt` + `values/strings_avrana_seerr.xml`.
  Needs Quick Connect enabled on Jellyfin and Seerr 3.x (`/auth/jellyfin/quickconnect/*`).
- Opening without the server: `SavedStateStore.kt` keeps each user's settings, libraries and last home page on the device;
  `ServerRepository.checkSession` confirms the sign-in afterwards and `reconnects` reloads what failed.
- Predictive search: `TitleSuggestions.kt` (matching), `SearchSuggestionService.kt` (known titles, recent searches),
  `SearchSuggestionsRow.kt` and `SearchKeyboard.kt`. `DiscoverCache.kt` keeps the last Discover rows.
- Playback (`PlaybackViewModel.kt`): "Still watching?" once a video has ended and pass-out protection has run out; a sleep
  timer in the playback settings (`PlayerFactory.sleepExpired` stays set until someone presses a key, and nothing starts
  by itself meanwhile); and the speed of a series is remembered per user in `KeyValueService` (`speed.<user>.<series>`).
  A speed chosen for anything but an episode carries on to the next films or videos on that page, until 1x is chosen.
  Play, from a remote or a phone, means "Continue" while a card is up for a finished video (`continueFromCard`).
- Faster start: home settings load during the check for the server plugin and wait for it only if nothing else is saved
  (`ServerRepository.awaitServerPluginInstalled`); `NavDrawerService.getAllUserLibraries` shares one answer for 30 seconds
  (`refresh = true` asks again); the Seerr row doesn't take one of the four places for loading rows.
- Measurements, in the log at INFO and without titles, ids or addresses (`util/StartTiming.kt`): "Session timing",
  "Home timing", "Playback timing" and "First frame after" (ExoPlayer only). Android's own "Fully drawn" is reported when
  the home page first shows a row.
- Artwork for the TV launcher (`ImageProvider`, which any app can call) is only loaded from `/Items/{id}/Images/` on a server
  saved on the device (`ImageProviderRules.kt`).
- The automatic update check starts 5 seconds after the app does and asks GitHub at most every 6 hours (`shouldFetch`);
  the 12 hours between prompts are separate.
- "Pick for me" in the nav drawer (`ui/pick/`, last unless the user reorders the drawer): a random unwatched film or series
  (`SurpriseService.kt`) or what fits in 20 to 90 minutes (`FitsIn.kt`, which filters by runtime because the server can't).
  Nothing is loaded until the page is opened, and picks are only kept in memory for the signed-in user.
- "Story so far" after the buttons of the focused episode on a season page (`Recap.kt`): the overviews of the last five earlier
  episodes the user has watched. It is hidden if there are none, and the previous season is only loaded if needed.
- Next-season offer (`NextSeasonOfferService.kt`): after the last episode the library has, a dialog offers to request the next
  season if Seerr lists one that is neither available nor requested, and the member may request. The lookup runs after
  playback has closed, gives up silently after 5 seconds, and "Not now" holds until the app is restarted.
- On the Discover page of an available series, members can request new seasons and cancel their own request while it is
  pending. Cancel is only shown if they have exactly one, which is checked again before it is deleted.
- "Lower quality automatically on weak Wi-Fi" in the advanced playback settings, off by default because it makes the server
  convert the video (`QualityPolicy.kt`): after 3 stalls, or 20 seconds of stalling, within 2 minutes, the stream is requested
  once more with a lower bitrate. This happens at most once per video, never for live TV, and doesn't change the viewer's own
  limit (`PlaybackViewModel.automaticMaxBitrate`). If the device then can't play the converted stream, playback goes back to the
  original once (`undoStepDown`). The thresholds have not been tried on a real weak connection.
- `avrana/`: the asset generator and the APK signing script; this file.

Internal identifiers stay upstream's on purpose: the Kotlin package `com.github.damontecres.wholphin`, the
`wholphin://` deep-link scheme, and the Jellyfin display-preferences client key `Wholphin` (renaming it would drop
server-side home settings). The home-row presets are named "Avrana Default" and "Avrana Compact".

## Brand assets

Resized, not redrawn, from the AVRANA brand package v1.1.0 (the source of the assets in `rcnechamkin/avrana`):
`04-Digital-Assets/App-Icons/android/` (adaptive foreground, legacy icon, background `#121214`) and
`02-Logo-Exports/Product-Lockups/RGB/png/avrana-media-lockup-horizontal_cream_1920w.png` (banner). Regenerate with:

```sh
uv run --no-project --with pillow python avrana/make_brand_assets.py PATH/TO/AVRANA-Brand
```

The brand assets are AVRANA, all rights reserved; they are not covered by the GPL that covers the code.

## Build

Needs JDK 21, Android SDK platform `android-37.0` + build-tools `36.0.0`, and a GitHub token with `read:packages`
for the playback extensions (ffmpeg, AV1, libmpv), passed through the environment only:

```sh
export ORG_GRADLE_PROJECT_WholphinExtensionsUsername=<github user>
export ORG_GRADLE_PROJECT_WholphinExtensionsPassword=$(gh auth token)
./gradlew :app:assembleAvranaRelease
avrana/sign-apk.sh app/build/outputs/apk/avrana/release/Wholphin-avrana-release-*-universal.apk \
    Avrana-Media-TV.apk PATH/TO/keystore.jks PATH/TO/password-file
```

Without the token the build still succeeds but logs "NOT found" for the extensions and uses the MPV stub.

## Pulling upstream updates

```sh
git fetch upstream --tags
git checkout avrana-branding
git merge vX.Y.Z          # a stable upstream tag, not develop (exception: v0.2 tracks develop for
                          # Jellyfin 12; go back to tags once upstream ships v1.2.0)
```

Conflicts can only occur in `app/build.gradle.kts` (the flavor block) or `WholphinApplication.kt` (two lines).
After merging, set `avrana/UPSTREAM_VERSION` to the merged upstream commit's version
(`git describe --tags --long --match='v*' <upstream commit>`, without the `v`): it decides which upstream upgrade steps
run on people's TVs. Then check that upstream hasn't added new launcher art or `Wholphin` user-facing strings
(`git diff vOLD vX.Y.Z --stat -- app/src/main/res/mipmap-* app/src/main/res/values/strings.xml`), rebuild, and
bump the release name. Keep the same signing key, or Android will refuse to update the installed app.


## Releases and updates (from v0.4.0)

- Version lives in `avrana/VERSION` (e.g. `0.4.0`). versionCode = 1000 + major*10000 + minor*100 + patch, so it always beats the old upstream-derived codes (63). Bump VERSION for every release, or the TV refuses the update.
- To release: raise `avrana/VERSION`, write `avrana/release-notes/X.Y.Z.md`, commit and push, then run `avrana/release.sh KEYSTORE.jks PASSWORD_FILE` on the machine with the signing key. It runs the tests and stops if any fail, then builds, signs, checks the key and playback libraries, asks once, and publishes.
- Tag releases `avrana-vX.Y.Z` (the fork also has upstream's `vX.Y.Z` tags); the release name stays `vX.Y.Z`.
- The app's updater reads `https://api.github.com/repos/rcnechamkin/avrana-media-tv/releases/latest`. The release **name** must be `vX.Y.Z`, and its assets must be named `AvranaMediaTV-release-<abi>.apk` (armeabi-v7a, arm64-v8a, x86, x86_64) plus `AvranaMediaTV-release.apk` (universal).
- Every APK must be signed with the same key (`avrana-media-tv-dev.jks`, backup on avrana at `~/backups/signing/`). A different key means every user has to uninstall and reinstall.
- People install with the steps in INSTALL.md.
