# Next steps — plan (written 2026-11-24, for a new session)

**Status 2026-11-24 (same day): items 1-5 BUILT** (commits on `anime-suite` in both repos, tests pass, PC installed).
Phone APK built (Desktop\AnimeTracker.apk) but NOT installed yet (phone's wireless debugging was off).
Left over: Details screen "sister seasons" still use the old BFS (item 4 part 2); Save to phone uses the folder as
its index (no Room table) and positions watched offline are sent only if the PC is reachable at that moment
(not queued). Real-phone checks of all five still to do.


Read both CLAUDE.md files first (this repo + `C:\Users\sinai\Desktop\video capture\CLAUDE.md`). Phone ↔ PC link
works (PC `app/phone_link.py`, phone `data/pclink/`). Build/test/install commands are in the CLAUDE.md files.
Phone install: adb over Wi-Fi is already paired (`adb devices` shows `adb-R5CY62NPWER-…`); ask the user first.
PC install: stop `VideoCapture`, robocopy `dist\Video Capture` → `%LOCALAPPDATA%\Programs\Video Capture`, start.
Order below = suggested order. Each item: PC part, phone part, tests, done when.

---

## 1. Exact aniplus links on the phone (ask the PC)
The phone's "Watch" (`AniPlusWatchProvider`, `WatchLinkSection`) still guesses. The PC knows exact pages.
- **PC** (`phone_link.py`): `GET /api/link/<id>/<ep>` → `{"url": ..., "exact": bool, "message": ...}` using
  `Library.watch_link(mid, ep, done)` (async callback → run on UI thread, wait ≤10 s; it may fetch aniplus pages).
  `exact` = `"/episode/" in url`; else the search URL / `not_out` message.
  Also `GET /api/next/<id>` → the episode Watch next would open (`Library.next_step`) — optional.
- **Phone**: `PcApi.link()`, `PcLinkRepository.link()`. Details screen: a **"Watch on aniplus"** button for the next
  episode (watched+1) and in the episode-box dialog ("Watch ep N on aniplus"). Order: PC exact link → old guess
  when the PC is off. Open in the browser (`Intent.ACTION_VIEW`). Cache links per (id, ep) in memory.
- **Tests**: PC `test_phone.py` (fake `watch_link` exact/search/not out); phone `PcLinkTest` (JSON parse, fallback).
- **Done when**: on the real phone, Watch opens the exact `aniplus.co/episode/<n>` page for a show on the list.

## 2. Save to phone (offline viewing)
Copy a PC episode to the phone at home, watch later without PC/internet.
- **PC**: nothing new — `GET /api/file/<id>/<ep>` already streams with ranges (resume a broken copy with `Range`).
- **Phone**: `data/offline/OfflineStore` (Room table `offline_episode`: aniListId, episode, title, path, size,
  done, bytes) → **needs DB migration 4→5** (never destructive). Download with WorkManager `OfflineCopyWorker`
  (foreground notification with progress, network NOT_ROAMING/UNMETERED preferred, resumable via Range into
  `getExternalFilesDir("offline")`; no storage permission needed). Episode-box dialog: "Save to phone" / "Delete
  from phone"; box shows 📱 when saved. Whole season: "Save next 3 episodes". `PcPlayerActivity` plays the local
  file when present (same resume + 85 % watched; position still sent to the PC when reachable, queued otherwise).
  Settings: space used + "Delete watched episodes" (auto-delete after watched = option, default on).
- **Tests**: migration test (Room `MigrationTestHelper` or in-memory open of v4 schema), copy resume logic with a
  fake source, player picks local file.
- **Done when**: airplane mode on the phone, a saved episode plays and is marked watched after reconnecting.

## 3. "On PC" counts on My List / phone Home
- **Phone only**: `SeasonGroupCard` / `AnimeCard`: small chip "⬇ 3 on PC" (+ "1 new" when an episode after your
  progress is on the PC) from `pcState.downloaded`. Optional phone "Up next" row on Discover: Watching shows with
  the next episode on the PC → tap = Play from PC.
- **Tests**: a pure function `pcBadge(anime, state)` in `PcLinkTest`.
- **Done when**: My List shows the chips matching the PC's Library.

## 4. Same season labels on phone and PC
PC `franchise.py` changed: split seasons → "Season N" with "Part 1 / Part 2" (first part labelled "Part 1" or
"Part 1 & 2" from the title when a season has several entries); movies one hop from the main line become
"Movie (year) · title — Add" rows (`movies`). Phone `FranchiseResolver.kt` has the old labels and no movies.
- **Phone**: port `franchise.number_seasons` + movie crawl (MOVIE nodes one hop from the main line, never crawl
  from them) into `FranchiseResolver.kt`; `SeasonGroupCard` rows for movies with "Add". Also switch the Details
  screen "sister seasons" from the old `getAnimeWithRelations` BFS to `FranchiseResolver` data.
- **Tests**: copy the new cases from the PC's `tests/test_franchise.py` into `FranchiseResolverTest` (same inputs →
  same labels). Room: franchise nodes may need a `format`/movie flag column → migration if so.
- **Done when**: Slime / Spy×Family / Dr. Stone groups read the same on both apps.

## 5. Phone player extras
- **Next episode**: near the end (credits / last 30 s) a "Next episode in 10 s" overlay if the PC has ep+1
  (`pcState.downloaded`) → open it (same activity, new intent). Setting on/off.
- **Skip intro**: PC already uses AniSkip by MAL id (`app/intros.py`). Either call AniSkip directly from the phone
  (needs MAL id: add `idMal` to the AniList query/DB → migration) or add PC `GET /api/intro/<id>/<ep>` →
  `{start, end}` from `intros.py` (simpler; PC already has MAL ids). Show a "Skip intro" button in the window.
- **Done when**: on a real episode the skip button appears at the opening and next-episode autoplays.

## Not code — tell the user / check together
- New-episode notification at 20:00 / 08:00 (Settings → "Allow alarms & reminders" for exact times).
- A full Download on PC from the phone → notification. Away from home over mobile data + Tailscale.
- PC sleep: downloads need the PC awake (Windows power: sleep "Never" when plugged in, or during the schedule).
- PC still untested: Netflix + real VLC tracking.
- Release build (no release keystore, `isMinifyEnabled=false`) — only if the user wants a signed release.
