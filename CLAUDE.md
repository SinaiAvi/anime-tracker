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
- No gradle wrapper in the repo. Use the cached Gradle and Android Studio's JDK:
  ```
  export JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"
  G=/c/Users/sinai/.gradle/wrapper/dists/gradle-9.6.0-bin/42k10rwplmzkhuboz9kdazi7s/gradle-9.6.0/bin/gradle
  $G :app:compileDebugKotlin | :app:testDebugUnitTest | :app:assembleDebug
  ```
- `local.properties` → `sdk.dir=C\:/Users/sinai/AppData/Local/Android/Sdk` (git-ignored).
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
  `SyncManager`. Single `AnimeViewModel` for all screens (Discover, My List, Details, History).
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

## Tests
`$G :app:testDebugUnitTest` — `SyncManagerTest` (8, Robolectric + in-memory Room + fake AniList) and
`FranchiseResolverTest` (3, same cases as the PC's `tests/test_franchise.py`).

## Ideas / not done yet (phone)
- "Download on PC" button + downloaded ✓ marks on the phone → needs a small cloud DB (planned: Firebase or
  similar; AniList can't store it). Not started.
- Built-in phone player for aniplus with auto "watched" at 85% (WebView + JS video hook). Not started.
- Port exact aniplus episode links (show page parsing) from the PC.
- Notifications for new episodes (AniList `nextAiringEpisode`), stats, scores/notes, widget, seasonal charts.
- Details screen "sister seasons" still use the old `getAnimeWithRelations` BFS (title-filtered); switch it to
  `FranchiseResolver` data.
- Release build: no release keystore; `isMinifyEnabled=false`.

## Git
Branch `anime-suite` (work) on top of `master` (original AI Studio import). Local only, no remote.
Author is set in the repo-local git config.
