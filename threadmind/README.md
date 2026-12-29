# ThreadMind

An Android keyboard and companion app for Google Messages: drafts replies, searches whole conversations and builds
contact notes.
The AI is Gemini Nano, run on the phone by Android AICore, so it needs no API key or account.

For personal sideloading only. Google Play doesn't allow `READ_SMS` for this kind of app.

## Install on a Galaxy S25 Ultra

1. **Settings > Security and privacy > Auto Blocker**: turn it off. You can turn it back on after installing.
2. Open the APK, allow installs from that app when asked, and install. Play Protect may warn about an unknown app.
3. Open ThreadMind and allow Messages and Contacts. If Android says the setting is restricted, tap **Open App info > ⋮ >
   Allow restricted settings**, then try again.
4. If the On-device AI card offers a download, tap it while on Wi-Fi.

5. Turn on the keyboard: in ThreadMind tap **Turn it on**, enable ThreadMind Keyboard, go back and tap **Switch to it**.

## Keyboard

- **Reply** drafts three answers; tap one to put it in the message box. Type a hint first to steer them. You press send.
- **Search** answers a question about the conversation. **Rewrite** changes what you typed. **Profile** shows saved notes.
- The name on the left is the conversation in use. Android doesn't tell keyboards which chat is open, so it starts on the
  most recent one. Tap the name to change it.
- 🌐 goes back to your previous keyboard. Hold it to choose one. Drag along the space bar to move the cursor.
- Word suggestions are learned from your sent texts. There is no swipe typing, automatic correction or voice typing.
- Typing is never stored. Password boxes get plain keys only.

If Gemini Nano refuses to run behind a keyboard, a small see-through window opens until the answer is ready.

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
| Keyboard, its panels and word suggestions | `keyboard/` |
| Floating bubble | `overlay/BubbleService.kt` |

- Messages stay in the app's private database. Text goes to Google only if you add a key and choose online Gemini.
- Quotes under search answers come from the database, not from the AI.
- Saving to a contact replaces only ThreadMind's own marked block in the note.

Fonts: Plus Jakarta Sans and Inter, under the SIL Open Font License (see `licenses/`).
