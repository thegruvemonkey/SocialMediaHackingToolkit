# ThreadMind

An Android companion for Google Messages: drafts replies, searches whole conversations and builds contact notes.
The AI is Gemini Nano, run on the phone by Android AICore, so it needs no API key or account.

For personal sideloading only. Google Play doesn't allow `READ_SMS` for this kind of app.

## Install on a Galaxy S25 Ultra

1. **Settings > Security and privacy > Auto Blocker**: turn it off. You can turn it back on after installing.
2. Open the APK, allow installs from that app when asked, and install. Play Protect may warn about an unknown app.
3. Open ThreadMind and allow Messages and Contacts. If Android says the setting is restricted, tap **Open App info > ⋮ >
   Allow restricted settings**, then try again.
4. If the On-device AI card offers a download, tap it while on Wi-Fi.

## Missing RCS chats on Android 17

Android 17 hides end-to-end encrypted RCS chats from every app except the default messaging app. Either import an
SMS Backup & Restore file made with "Back up as default SMS app", or run this once from a computer and tap **Rescan**:

    adb shell appops set com.threadmind.app READ_RESTRICTED_MESSAGES allow

## Build

Needs JDK 17+ and Android SDK 37.2.

    ./gradlew :app:testDebugUnitTest :app:assembleRelease

Without a `keystore.properties` file (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`), the release build is signed
with the local debug key. Android only installs an update over an app signed with the same key.

## How it works

| Part | Where |
| --- | --- |
| SMS/MMS/RCS reading | `data/SmsSync.kt` |
| XML, text and CSV import | `data/Importer.kt` |
| Storage, FTS4 index, de-duplication | `data/Db.kt`, `data/MessageStore.kt` |
| Contact note merge and write | `data/Profile.kt`, `data/ContactsRepo.kt` |
| Gemini Nano, and optional online Gemini with your own key | `ai/NanoEngine.kt`, `ai/CloudEngine.kt` |
| Replies, search and full sweep, profiles | `ai/*Service.kt` |
| Floating bubble | `overlay/BubbleService.kt` |

- Messages stay in the app's private database. Text goes to Google only if you add a key and choose online Gemini.
- Quotes under search answers come from the database, not from the AI.
- Saving to a contact replaces only ThreadMind's own marked block in the note.

Fonts: Plus Jakarta Sans and Inter, under the SIL Open Font License (see `licenses/`).
