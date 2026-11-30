# Anime Tracker (Android) — notes for future sessions

Part of a two-app "anime suite". The other app is **Video Capture** (Windows, Python):
`C:\Users\sinai\Desktop\video capture` — read its `CLAUDE.md` too.

| App | Role |
| --- | --- |
| **Anime Tracker** (this, Android, Kotlin/Compose) | Anime only. AniList list on the phone, history entry, franchise grouping. |
| **Video Capture** (PC) | Downloader + browser extension + Library (AniList **and Trakt**), built-in player, VLC/Netflix tracking. |

The two apps never talk to each other directly. **AniList is the shared source of truth** (both read/write the
user's AniList list). Trakt (non-anime) is PC-only by the user's choice ("the phone app is anime only").

## User goals (from the user, 2026-11-23)
- Pick an episode → go to the site (aniplus.co, Hebrew-subbed anime) → download → app knows it was
  downloaded/watched. **No manual tracking** except entering past history once.
- Phone + PC in sync. "Make the app much more than it is." Fine with merging apps if needed (not done).
- Watching outside the apps (Netflix, VLC, other players) should be tracked (PC side does this).

## Build / run / install
- Gradle wrapper (added 2026-11-30, Gradle 9.6.0) + Android Studio's JDK:
  ```
  export JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"
  ./gradlew :app:compileDebugKotlin | :app:testDebugUnitTest | :app:assembleHome   (assembleDebug for debug)
  ```
  (`G=` below in these notes = `./gradlew`.)
- `local.properties` → `sdk.dir=C\:/Users/<you>/AppData/Local/Android/Sdk` (git-ignored; Android Studio writes it
  when the project is opened).
- **Work moved to the user's desktop PC (RTX 2080 Ti) on 2026-11-30.** The laptop (Zenbook 14, Arc 140T) made the
  transfer kit "Anime suite - move to PC" (Desktop): `.env`, `debug.keystore`, Video Capture's `app/tools`,
  `app/ffmpeg`, `tests/media`, the app data and Claude's memory, plus `SETUP-ON-PC.md` / `restore.ps1`.
- `.env` (git-ignored) holds `ANILIST_CLIENT_ID=<number>` → `BuildConfig.ANILIST_CLIENT_ID` (secrets plugin;
  `.env.example` has the placeholder 0). AniList API client: anilist.co/settings/developer, redirect
  `animetracker://anilist-auth`. The PC app uses the **same** client id.
- **Signing**: debug builds are signed with `debug.keystore` in the project root (git-ignored copy of
  `C:\Users\sinai\.android\debug.keystore`). Keep it — a different key forces uninstall on the phone.
- APK: `app/build/outputs/apk/debug/app-debug.apk` (copy on Desktop: `AnimeTracker.apk`).
- Package id: `com.aistudio.animetracker.bhkjpz` (kept from AI Studio; namespace `com.example`).
- **Phone**: Galaxy S25 Ultra (SM-S938B), Android 17. Install over Wi-Fi: phone → Developer options →
  Wireless debugging → "Pair device with pairing code"; `adb pair <ip>:<pairport> <code>`,
  `adb connect <ip>:<port>`, `adb -s <ip>:<port> install -r AnimeTracker.apk`. adb:
  `%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe`. Emulator AVD `Medium_Phone_API_37.0`
  (if adb says "unauthorized": `adb kill-server`, start emulator, then adb).
- Old AI-Studio app data backup (87 entries, not imported by user's choice):
  `C:\Users\sinai\Desktop\AnimeTracker old app backup\` (Room DB v2).

## Architecture
- `AnimeTrackerApp` → `AppContainer`: one DB, one Retrofit `AniListApi`, `AnimeRepositoryImpl`, `AuthStore`,
  `SyncManager`. Single `AnimeViewModel` for all screens (Discover, My List, Details, History, Settings). Also `pcLinkStore`, `pcLink`, `airing` (PC link).
- **Room DB v4** (`AnimeDatabase`): `saved_anime` (+ sync columns `remoteEntryId`, `pendingSync`,
  `localUpdatedAt`) and `franchise_node` (cached AniList relation graph). Migrations 2→3→4; schemas exported
  in `app/schemas`. **Never** use destructive migration; every schema change needs a Migration.
- **Writes**: `repository.stepEpisode` / `updateUserState` = one transaction from stored data; status/progress
  changes set `pendingSync` and call `onUserStateChanged` → `SyncManager.requestUpload()` (3 s debounce).
  Removing a synced entry leaves a "tombstone" row (no status, 0 eps) until the delete reaches AniList.
- **Sync** (`data/sync/SyncManager.kt`): download list (MediaListCollection chunks) → merge (remote wins unless
  local pending; first sync: higher progress wins) → upload pending (SaveMediaListEntry / DeleteMediaListEntry).
  Runs on app start, on resume (>2 min), after changes, "Sync now". 401 → signed out, list kept.
- **Auth**: implicit grant; `AuthStore` (DataStore, excluded from backups) holds token + user; sign-in via
  browser → `animetracker://anilist-auth#access_token=…` intent filter on `MainActivity` (singleTop).
- **Franchise grouping** (`data/franchise/FranchiseResolver.kt`) — identical rules to the PC's `franchise.py`:
  union over PREQUEL/SEQUEL/PARENT/SIDE_STORY/SUMMARY/ALTERNATIVE/SPIN_OFF (ignore CHARACTER/OTHER…);
  crawl only PREQUEL/SEQUEL beyond the list (≤15 rounds, ≤400 nodes, 50 ids per request, refresh weekly);
  seasons = TV/TV_SHORT on the main line by air date; "Part/Cour 2+ / Kouhen" continues the previous season;
  single-season show = "TV series"; movies/OVAs labelled with year. Groups expose `earlierMissing`
  ("Mark watched" row) and `nextMissing` (next/announced season, "Add"); `newSeason` floats a group to the top.
- `WatchStatus`: WATCHING/COMPLETED/PLANNED/PAUSED/DROPPED ↔ AniList CURRENT/COMPLETED/PLANNING/PAUSED/DROPPED
  (REPEATING → WATCHING).
- aniplus links on the phone (`AniPlusWatchProvider`) are still the old guessy ones (Hebrew title table +
  search URL + a few hard-coded ids). The PC has the exact method (see Video Capture notes) — port it later.


## PC link (Video Capture = this phone's server, built 2026-11-24)
No cloud DB (user refuses paid ones): the PC app serves a small authenticated API (`app/phone_link.py` there,
port 9615, switched on in its Settings → Phone, QR code). Away from home: **Tailscale** (free; PC's 100.x address).
- `data/pclink/`: `PcLinkConfig` (parses `animetracker://pc-link?n=&p=&h=<ips,comma>&t=<code>`, or typed in),
  `PcLinkStore` (DataStore `pc_link`, excluded from backups: link, last working host, asked-for episodes,
  notification switches, airing-check time), `HttpPcApi` (OkHttp + org.json, Bearer code, 3 s connect timeout),
  `PcLinkRepository` (state flow: downloaded map, busy, requested; tries the last host, then all addresses in
  parallel; polls every 60 s while the app is open, 15 s while something asked is pending; asked episodes that
  appear on the PC → `onFinished` → notification; asked > 3 days and not busy → dropped).
- Pairing: Settings tab (bottom nav) → Scan QR code (Google code scanner, `play-services-code-scanner`, no camera
  permission) or the phone camera opens the link (intent filter `animetracker://pc-link` on `MainActivity`), or
  "Type it in". Unreachable-but-not-refused links are still saved (works once home).
- Details screen: "On your PC" section (`ui/components/PcEpisodesSection.kt`): episode boxes ⬇ (on PC → Play from
  PC), … (line/Chrome/downloading), tap → Download on PC; "Download the whole season on PC" (`season: true`).
- `player/PcPlayerActivity` (Media3 ExoPlayer 1.10.1, `DefaultHttpDataSource` with the Bearer header, range
  requests): resume = the newer of the phone's stop (prefs `pc_player`) and the PC's (`/api/position`, asked
  before playing, 3 s max); sends its position to the PC every 15 s while playing and on stop (`final`), marks the episode watched at 85 % (≥1 min videos) through
  `repository.updateUserState` → AniList sync.
- Notifications (`data/notify/`): channels "Downloaded on the PC" / "New episodes"; `BackgroundCheckWorker`
  (WorkManager, every 30 min, network) refreshes the PC; at the first check after 08:00 and 20:00 (`AiringChecker.SLOTS`, user's choice) `AiringChecker` (AniList `airingSchedules` for
  Watching shows between the last check and now, max 2 days back, first run starts from now). Also checked on
  app resume. Tapping opens `animetracker://anime/<id>` (nav deep link to Details). POST_NOTIFICATIONS asked
  once at first start; Settings shows "Allow notifications" if off.
- Cleartext HTTP allowed (`res/xml/network_security_config.xml`) because PC addresses are only known at run time.
- Background work only when needed (user's choice): new episodes = ONE check per announcement, alarm at 08:00 /
  20:00 (`AiringAlarmReceiver` -> `AiringWorker`; exact if the user allowed "Alarms & reminders", else Android may
  run it up to ~1 h later; re-set after reboot); the PC = `PcRequestsWorker` every 30 min ONLY while asked-for
  episodes are pending (`onPending`). Requests made while the PC is off/asleep are queued (`Requested.sent=false`,
  episode 0 = whole season) and sent at the first successful contact.
- Also (2026-11-24): "▶ Watch episode N on aniplus" (PC `/api/link`, exact page; phone guess when the PC is off),
  "⬇ N on PC · M new" on My List rows, player "Skip intro/recap" (PC `/api/intro` = AniSkip) and "Episode N+1 in
  10 s" at the credits/end (Cancel), **Save to phone** (`data/offline/Offline.kt`: `OfflineStore` = folder
  `getExternalFilesDir/offline`, files `<id>_<ep>.<ext>`, `.part` while copying; `OfflineCopyWorker` foreground
  dataSync with progress notification, Range resume; player plays `file://` via `DefaultDataSource`; deleted after
  watched), season labels like the PC (Part 1, "Part 1 & 2", movies suggested via `FranchiseGroup.movies`).
- 4K copies (2026-11-29): the PC's `/api/file` sends an episode's 4K copy when it has one
  (`PcLinkRepository.fileUrl` adds `?hz=<screenHz>`, set in `AnimeTrackerApp` from the display's best mode;
  ≥100 Hz → the PC's smooth 4K 144 copy). `PcPlayerActivity`: decoder errors 4001–4005 on a stream → retries
  `&original=1` at the same spot. `OfflineCopyWorker` keeps the ETag in `<file>.part.etag` and resumes with
  If-Range (a different file → the PC sends it whole).
- **TV app** (2026-11-29; same APK, user's TCL Smart TV Pro = Google TV, Android 14, 4K 60 Hz, MediaTek HEVC
  decoder; installed over network adb `192.168.1.126:5555`): manifest leanback (not required) + LEANBACK_LAUNCHER +
  `drawable-xhdpi/tv_banner.png`, touchscreen/camera/orientations not required. `ui/Tv.kt`: `Tv.isTv` (uiMode
  TELEVISION; debug builds: `adb shell setprop debug.animetracker.tv 1`), `Modifier.remoteLeavesUpDown()` on every
  text field (Compose fields keep the arrow keys; TV: keyboard only after OK). TV layout: `NavigationRail` on the
  left instead of the bottom bar (MainActivity), strong focus highlight via `LocalRippleConfiguration` (Theme.kt).
  Pairing without camera: Settings → "Find the PC" (`PcLinkRepository.discover` pings `/api/ping` on the /24 of
  each IPv4 address, debug port override `debug.animetracker.pcport`) → "Link" (`pairByAsking`: POST `/api/pair`,
  the PC shows "Allow?", poll `/api/pair/<id>` → the QR link; the found address goes first). No browser on TVs:
  "Sign in with the PC's account" (`/api/anilist` → `syncManager.signIn`), done automatically after TV pairing.
  `decodes4k` / `decodes4k144` (MediaCodecList HEVC caps, AnimeTrackerApp) → `&smooth=0` / `&original=1`.
  PcPlayerActivity: OK presses Skip intro / Next episode while they show. Verified on the real TV: linked,
  signed in, list synced, 4K copy streamed (HEVC 3840x2160, hardware decoder, ~0 dropped frames).
  My List header scrolls with the list. TV text fields are read-only until OK (`rememberTvField`, then the
  keyboard opens). Player: "Version" (original or a PC 4K copy; `/api/downloaded` lists `copies`,
  `PcLinkRepository.versions/pickVersion`, `&copy=`) and "Info" stats (version, size/codec/fps/bitrate, decoder,
  screen mode, frames shown/dropped, buffer); remote Info key = stats, Menu = version.
- PC at a new address (cable → Wi-Fi, new DHCP lease): when no saved address answers, `PcLinkRepository.rediscover`
  pings this /24 (`localPrefixes` from AnimeTrackerApp), asks each Video Capture found with the saved code, and
  saves the one that answers first in the link (Tailscale addresses kept). Once a minute at most.
- **Robustness (2026-12-01)**: `CrashLog.kt` - every `viewModelScope.launch(guard)` / player / appScope coroutine
  runs under a CoroutineExceptionHandler (logs to `files/crash_log.txt`, shows a short message, app keeps running);
  uncaught crashes are logged too. `Context.openSafely(intent)` for every external page (TVs: no browser, fewer
  settings screens). Lazy list keys are de-duplicated. Monkey test (emulator, 4000 events): no crash / ANR.
- **TV focus**: `Modifier.tvContentArea()` on the content next to the rail - Up/Down never exit to the tabs (only
  Left), focus that vanishes comes back into the content. NOT `focusRestorer()`: in Compose 1.7 it crashes with
  long lazy lists ("Release should only be called once"). TV text fields: Left/Right move on until OK.
  My List groups start closed (`expandedGroupIds`), "Open all / Close all" button; on TV a group opens at once
  with a fade and closes at once (height animation stuttered and let the remote land on vanishing rows), and the
  header keeps the focus after closing.
- **Builds for devices: `$G :app:assembleHome`** (`app/build/outputs/apk/home/app-home.apk`): release speed (not
  debuggable - debug Compose lagged on the TV), signed with `debug.keystore` so it installs over debug builds.
  Debug-only switches (`debug.animetracker.*` props) are off in it.
- Emulator e2e (2026-11-24, fake PC on 10.0.2.2:19617): pairing link cold/warm start, ⬇ marks, Download on PC,
  Play from PC streaming all worked. **Not yet installed on the real phone / tried with Tailscale.**

## Tests
`$G :app:testDebugUnitTest` — `SyncManagerTest` (8, Robolectric + in-memory Room + fake AniList) and
`FranchiseResolverTest` (3, same cases as the PC's `tests/test_franchise.py`), `PcLinkTest` (8: link parsing,
PC JSON as the PC sends it, ZXing decodes the PC's own QR (`src/test/resources/pc_link_qr.txt`, regenerate with
`VC_QR_FIXTURE=<path> python tests\test_phone.py` on the PC), host fallback home↔Tailscale, wrong code,
finished-download notifications, airing parse).

## Ideas / not done yet (phone)
**Planned next (detailed plan): `NEXT_STEPS.md`** — exact aniplus links via the PC, save to phone (offline),
"on PC" counts on My List, same season labels as the PC, player next-episode + skip intro.
- Built-in phone player for aniplus with auto "watched" at 85% (WebView + JS video hook). Not started.
- Port exact aniplus episode links (show page parsing) from the PC.
- Stats, scores/notes, widget, seasonal charts.
- Details screen "sister seasons" still use the old `getAnimeWithRelations` BFS (title-filtered); switch it to
  `FranchiseResolver` data.
- Release build: no release keystore; `isMinifyEnabled=false`.

## Git
Branch `anime-suite` (work, default on GitHub) on top of `master` (original AI Studio import). Remote: private GitHub repo `SinaiAvi/anime-tracker` (pushed as the SinaiAvi account; this PC's Git also has another saved account, so the remote URL names SinaiAvi).
Author is set in the repo-local git config.
