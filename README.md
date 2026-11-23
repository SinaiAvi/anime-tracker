# Anime Tracker

Android app to discover anime and track what you watch. The list syncs with your **AniList**
account, so it stays the same on your phone, the PC app and the AniList website.

## One-time AniList setup (about 2 minutes)

1. Create a free account at https://anilist.co (skip if you have one).
2. Open https://anilist.co/settings/developer and click **Create New Client**.
   - **Name:** Anime Tracker
   - **Redirect URL:** `animetracker://anilist-auth`
   - Save. Copy the number shown as **ID** (the Client ID). The secret is not needed.
3. In this project folder, create a file named `.env` containing:
   ```
   ANILIST_CLIENT_ID=12345
   ```
   (use your own number). `.env` is git-ignored.
4. Build and install the app (Android Studio → Run, or `gradle :app:installDebug`).
5. In the app: **My List → Sign in with AniList** → approve. You come back to the app signed in,
   and the list syncs.

## How syncing works

- Every change (episode +1, status, "watched up to") is saved on the phone at once and uploaded
  to AniList a few seconds later. Offline changes wait and upload on the next sync.
- The app downloads your AniList list when it starts, when you return to it (after 2+ minutes),
  and when you tap the sync button on My List.
- A change made on the phone that has not been uploaded yet is never overwritten by AniList.
- First sign-in: shows already on the phone are uploaded; if a show is on both sides, the one with
  more watched episodes wins.
- Removing a show removes it from AniList too. Signing out keeps the list on the phone.

## Entering shows you watched before

**My List → Add shows you've already watched.** Search, then tap **Completed** or
**Up to ep…** (type the last episode you saw). On a show's page you can also tap the progress
numbers to set them directly. Each season is a separate entry on AniList, so mark each season.

## Development

- Unit tests: `gradle :app:testDebugUnitTest` (sync rules are covered in `SyncManagerTest`).
- Database schemas are exported to `app/schemas`. Every schema change needs a `Migration` in
  `AnimeDatabase` — the app never wipes the list on update.
