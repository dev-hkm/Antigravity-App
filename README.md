<div align="center">

<img src="icon.png" alt="Antigravity Client Logo" width="112" height="112" />

# Antigravity Client

**Multi-account Android client for Google Antigravity Remote — powered by Mozilla GeckoView for isolated profiles, native in-app Google Sign-In, Live Voice, clipboard image paste, and mobile-first ergonomics.**

<p>
  <img src="https://img.shields.io/badge/Version-1.14.0-4E73DF?style=flat-square" alt="Version 1.14.0" />
  <img src="https://img.shields.io/badge/Kotlin-2.4-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin 2.4" />
  <img src="https://img.shields.io/badge/Jetpack_Compose-Material_3-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white" alt="Jetpack Compose Material 3" />
  <img src="https://img.shields.io/badge/Engine-GeckoView_157-FF7139?style=flat-square&logo=firefox&logoColor=white" alt="GeckoView 157" />
  <img src="https://img.shields.io/badge/Android-API_26%2B-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android API 26+" />
  <img src="https://img.shields.io/badge/License-MIT-111113?style=flat-square" alt="License: MIT" />
</p>

Built by **[Trần Hoàng Khánh Minh (`dev-hkm`)](https://khanhminh.tech/)** — *Turning Ideas Into Products.*

</div>

---

## Why Antigravity Client?

Running Google Antigravity Remote inside a regular mobile browser or Android `WebView` breaks fast:

1. **Multi-account juggling**: Switching between personal, work, or team Google accounts in one browser mixes cookies and forces constant sign-outs.
2. **WebView OAuth walls**: Google blocks `accounts.google.com` sign-in inside Android `WebView` (`X-Requested-With`), and bouncing to an external Custom Tab cannot pass session cookies back into an embedded container.
3. **Desktop-assumed UI & input gaps**: Split-view sidebars crush down on narrow screens, hover-based Radix/Base UI submenus fire on first tap, clipboard image pastes silently drop, and `WebView` omits modern Gecko/Firefox extension hooks.

**Antigravity Client** solves this by embedding Mozilla's standalone **GeckoView 157** engine, isolating every profile inside its own `contextId` container, and bundling a built-in WebExtension bridge tailored for mobile.

---

## Key Features (`v1.14.0`)

### Standalone GeckoView Browser & OAuth
- **In-App Google Sign-In**: Runs on Mozilla Gecko rather than Android System `WebView` — zero `X-Requested-With` injection, permissive cross-origin cookies for auth relays, and `ActivityDelegate` support for FIDO/passkey flows.
- **Upgraded Inline OAuth / Popup Toolbar**: `window.open` flows (Google Sign-In, GitHub, Google Drive, etc.) swap onto the active `GeckoView` with **Back**, **Forward**, **Reload**, **Open in External Browser** (Custom Tabs), **Close**, title, and HTTPS lock domain indicator.
- **Downloads (`DownloadManager`)**: Handles `onExternalResponse` downloads cleanly with filename guessing and system download notifications.
- **Settled IME Resizing**: Uses `WindowInsets.imeAnimationTarget` (Android 11+) so the viewport resizes once cleanly when opening or dismissing the keyboard without per-frame `SurfaceView` thrashing.

### Voice, Notifications & File / Clipboard Workflows
- **Voice Dictation & Live Voice Ready**: Declares `RECORD_AUDIO` and `MODIFY_AUDIO_SETTINGS`, wires `ActivityResultContracts.RequestMultiplePermissions()` into `onAndroidPermissionsRequest`, and implements `onMediaPermissionRequest` (auto-granting microphone on trusted `antigravity.*` origins and prompting for camera or third-party hosts).
- **Native Android Notifications**: Bridges GeckoView `WebNotificationDelegate` and Service Worker notifications into Android system alerts (`POST_NOTIFICATIONS` on Android 13+, channel `antigravity_agent_alerts`) with a Settings toggle.
- **Reliable File Uploads**: Materializes Android Photo Picker / Scoped Storage `content://` URIs into `cacheDir/gecko_uploads` on `Dispatchers.IO` before calling `FilePrompt.confirm()` with `file://` URIs, plus `.ext` / comma-separated MIME normalization.
- **3-Way Android Clipboard Image Paste**:
  - **Keyboard clipboard strip** (Gboard / Samsung Keyboard): `AntigravityGeckoView` advertises `image/png`, `image/jpeg`, `image/gif`, `image/webp`, `image/*` via `EditorInfoCompat.setContentMimeTypes` and intercepts `InputConnection.commitContent`.
  - **Floating selection toolbar**: `AntigravitySelectionActionDelegate` (extends `BasicSelectionActionDelegate`) adds **Paste image** and intercepts **Paste** when the clipboard holds an image URI.
  - **Settings fallback**: One-tap **Paste Clipboard Image into Input** button inside `SettingsBottomSheet`.
  - **Page-world dispatch**: Creates real `File` + `DataTransfer` + `ClipboardEvent('paste')` objects in the page realm (`window.wrappedJSObject` / `page_paste.js`) so React, Lexical, and `<textarea>` composers receive pasted images natively.

### Multi-Account Isolation & UI Polish
- **Container Partitions (`account_<id>`)**: Isolated cookies, `localStorage`, and site data via `GeckoSessionSettings.Builder().contextId(...)`, plus one-tap **Reset Current Account Session**.
- **2D HSV Profile Color Picker**: Live avatar preview, interactive Saturation × Value canvas, rainbow Hue bar, editable `#RRGGBB` input, and 12 preset swatches.
- **Apple Motion System (`AppMotion.kt`)**: Unified Apple bezier curves, interruptible springs, momentum-projected drag pill (`VelocityTracker`), GPU-only `graphicsLayer` press-scale and staggered sheet entrances, and Reduce Motion awareness.
- **Session Utilities**: Quick Navigation bar (**Back / Forward / Home / Copy URL**), **Keep Screen On** (`FLAG_KEEP_SCREEN_ON`), customizable draggable Floating Pill, Dynamic Color (Material You), and `skipPartiallyExpanded = true` bottom sheets.

### Built-In WebExtension (`antigravity_ext`)
- Converts `[data-testid="sidebar-split"]` on `< 768px` viewports into a slide-over drawer with tap-outside dismissal.
- Touch-scroll polish for Enhanced File Viewer, `/btw` dialogs, code blocks (`pre`), and Remote Control sidebar lists.
- Base UI/Radix touch effort & context-window submenu bridge (`effort_picker.js`).
- Matches `antigravity.google`, `antigravity.google.com`, `*.antigravity.google.com`, and `antigravity.static.usercontent.goog`.

---

## Engineering Notes & Lessons Learned

Hard-won lessons discovered while building and shipping GeckoView-based Android web wrappers (`Antigravity`, `GoogleFlow`, `Qoder`):

1. **Single-Surface Popup Swapping Prevents Recents ANRs**
   Opening a second `GeckoView` inside a Compose `Dialog` for OAuth popups plus per-frame `Modifier.imePadding()` caused severe `SurfaceView` contention and Android ANR dialogs when switching apps via Recents. Keeping a **single `GeckoView`** and swapping `mainSession` / `popupSession` onto it alongside settled `WindowInsets.imeAnimationTarget` padding and `PRIORITY_HIGH` eliminated the freeze.
2. **Materialize `content://` URIs Before `FilePrompt.confirm()`**
   In GeckoView 157, `FilePrompt.getFile()` passes `content://` URIs to `IntentUtils.resolveDocumentUri()` / `resolveContentUri()`, which can fail silently under Scoped Storage or Android Photo Picker. Copying selected streams to `cacheDir/gecko_uploads/<ts>_<idx>/<filename>` on `Dispatchers.IO` and confirming with `Uri.fromFile(...)` makes uploads rock-solid across Android versions.
3. **Why Image Paste Breaks in GeckoView (and How to Fix It)**
   Bytecode inspection of GeckoView 157 reveals three gaps:
   - `GeckoInputConnection.performContextMenuAction(android.R.id.paste)` only reads `Clipboard.getText()` and ignores image URIs.
   - `GeckoEditable` omits `image/webp` from `EditorInfo.contentMimeTypes`, hiding clipboard screenshots on several keyboards.
   - WebExtension content scripts run behind Firefox's `XrayWrapper` barrier, so a `ClipboardEvent` built in content-script scope can hide `clipboardData.files` from page-world React. Constructing `File`, `DataTransfer`, and `ClipboardEvent('paste')` via `window.wrappedJSObject` / `page_paste.js` fixes all three.
4. **Never Hard-Reject `PermissionDelegate` Defaults**
   GeckoView denies `PERMISSION_DESKTOP_NOTIFICATION`, `onAndroidPermissionsRequest`, and `onMediaPermissionRequest` unless explicitly implemented. Wiring `POST_NOTIFICATIONS` + `WebNotificationDelegate` unlocks web alerts, while wiring `RequestMultiplePermissions` + `onMediaPermissionRequest` unlocks Voice dictation and Live Voice.
5. **External Browser Action Should Target `currentUrl`**
   Always launch `currentUrl.ifBlank { activeAccount.url }` in Custom Tabs rather than `activeAccount.url`, otherwise users reviewing GitHub/Drive OAuth pages get bounced back to the dashboard home URL.
6. **Consistent Signing & Large-APK Delivery**
   Bundling `geckoview-omni-arm64-v8a` produces ~101 MB APKs (`> 50 MB` Telegram limit). Keeping one signing key enables seamless in-place updates, and routing delivery through Cloudflare R2 + IPv4 Telegram API (`curl.exe -4`) avoids Windows TLS/IPv6 timeouts.
7. **Adaptive Icon Safe-Zone Scaling**
   Scale transparent foreground glyphs to **~43%** of the `108dp` Adaptive Icon canvas (~64% of the `72dp` visible mask) to match native Play Store icon proportions and avoid clipped or oversized launcher icons.

---

## Project Structure

```text
app/src/main/
├── assets/antigravity_ext/     # Built-in GeckoView WebExtension (CSS, document_start, page_paste, effort_picker)
├── java/com/hkm/antigravity/
│   ├── MainActivity.kt         # Edge-to-edge activity & repository wiring
│   ├── browser/
│   │   ├── AppNotificationHelper.kt   # WebNotificationDelegate -> Android NotificationCompat bridge
│   │   ├── ClipboardImageHelper.kt    # ClipboardManager & InputContentInfo image reader (Base64 bridge)
│   │   └── GeckoRuntimeHolder.kt      # Singleton GeckoRuntime, ETP/cookies, extension & notification setup
│   ├── data/
│   │   ├── model/              # Account & AppSettings models
│   │   └── repository/         # SharedPreferences + Gson persistence
│   └── ui/
│       ├── components/         # AntigravityGeckoView, SelectionActionDelegate, Floating Pill, Sheets, Color Picker
│       ├── screens/            # MainScreen (launchers, IME settling, BackHandler, Keep Screen On)
│       └── theme/              # AppMotion (Apple Motion tokens), Material 3 theming, Lucide icon aliases
desktop/                        # Legacy Electron desktop companion prototype
tools/                          # Automated Playwright fixture test for EffortPickerBridge
```

---

## Tech Stack

- **UI & Motion**: Jetpack Compose, Material 3, Edge-to-Edge `WindowInsets`, custom `AppMotion` spring tokens
- **Browser Engine**: Mozilla GeckoView (`org.mozilla.geckoview:geckoview-omni-arm64-v8a:157.0.20261005135250`)
- **Language & Build**: Kotlin `2.4.20`, Android Gradle Plugin `9.2.1`, Min SDK 26 / Target SDK 36 / Compile SDK 37.1
- **Persistence & Networking**: SharedPreferences + Gson, AndroidX Browser (Custom Tabs), `DownloadManager`

---

## Building from Source

```bash
git clone https://github.com/dev-hkm/Antigravity-App.git
cd Antigravity-App
```

Configure `sdk.dir` in `local.properties`, then build:

```bash
./gradlew assembleRelease
```

The APK (`arm64-v8a`) is written to `app/build/outputs/apk/release/`.

---

## License

Released under the [MIT License](LICENSE).
