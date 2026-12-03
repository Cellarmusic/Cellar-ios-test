# Cellar for Android and iOS

Your desktop Cellar UI, wrapped with Capacitor. Same player, library, themes and wallpapers.

## Build (needs Node 18+, JDK 17, Android Studio)

```bash
npm run setup        # works on Windows/Mac/Linux; installs deps, creates android/, installs the Cellar plugin (safe to re-run)
npx cap open android # opens Android Studio -> press Run (phone with USB debugging, or emulator)
```
After editing anything in `www/`: `npx cap sync android`.

## What changed vs. desktop
| Desktop (Electron) | Android |
|---|---|
| `main.js` / `preload.js` bridge | `www/native-shim.js` + `android-src/CellarStoragePlugin.java` |
| Folder picker + disk scan | Android folder picker (Storage Access Framework), permission persists across restarts |
| `file://` / `cellar://` audio URLs | Loopback server in the plugin streams the files with Range support (token-protected, 127.0.0.1 only) |
| `library.json` in userData | IndexedDB |
| Wallpapers copied to userData | Stored as blobs in IndexedDB |
| Move to Recycle Bin | Permanent delete (Android has no per-app trash) |
| Drag & drop | Removed (unused on touch) |

Music is never copied; it stays in your folders and is read in place.

## Not verified yet — check these first on a device
1. Folder scan + play on a real library (large libraries: first scan is slow because tags are read per file).
2. **Background playback / lock screen.** Audio may pause when the screen locks. If it does, the fix is a foreground-service plugin (next step).
3. Touch layout: it reuses the existing ≤900px responsive rules (top nav, bottom player bar). Expect to tune spacing.
4. Long-press on a track should open the context menu.

## iOS (needs a Mac with Xcode 26, CocoaPods, Node 18+)

```bash
npm run setup:ios    # installs deps, creates ios/, sets background audio, icon, launch screen (safe to re-run)
npx cap open ios     # Xcode: App target > Signing & Capabilities > pick your Team > Run
```
After editing anything in `www/`: `npx cap sync ios`.

### No Apple device?
You don't need a Mac or an iPhone to get started:
- Every push runs `.github/workflows/ios-build.yml` on GitHub's free Mac (Actions tab → **iOS build**). Green = it compiles **and** launches on an iPhone simulator without crashing.
- Each run uploads artifacts: simulator screenshots + logs, the simulator app, and an unsigned `Cellar-unsigned.ipa`.
- To try it on a real iPhone, someone with one signs the .ipa for free with **Sideloadly** or **AltStore** and a free Apple ID (app must be re-signed every 7 days).

Full step-by-step plan and current progress: [STAGES.md](STAGES.md).

| Android | iOS |
|---|---|
| `android-src/CellarStoragePlugin.java` | `plugins/cellar-storage/ios/.../CellarStoragePlugin.swift` |
| Storage Access Framework folder picker | System folder picker; access kept with security-scoped bookmarks |
| Loopback server streams the files | Files read in place through Capacitor's built-in file route (Range supported) |
| Foreground service + notification controls | Background audio mode + lock screen / Control Center via Media Session |
| mp3, flac, wav, m4a, ogg, opus | mp3, flac, wav, m4a (iOS can't play ogg/opus) |

iOS notes:
- Music folders can be anywhere the Files app reaches (On My iPhone, iCloud Drive, USB drive). Only iCloud files already downloaded on the phone show up (tap Download in Files first).
- "On My iPhone > Cellar" is the app's own folder: copy music there from Files or Finder.
- Visualizer + beat sync work while the screen is on (fed by a silent synced copy of the song). Crossfade / fade in-out are off on iOS: iOS doesn't let the app change volume while playing. Playback keeps going when locked.
- Volume follows the phone's volume buttons (iOS ignores in-app volume).
- Delete is permanent (no per-app trash).

## Mobile UI notes (v2)
- Bottom tab bar (Home, Search, Library, Favorites, Playlists), floating mini player, full-screen player sheet (swipe down to close, swipe up on the mini player to open, Android back closes it).
- Long-press or tap the ⋯ on a track for the action sheet (play next, queue, favorite, playlist, remove).
- Home: every section (Recently played / added / Recommended) keeps its own track list, so a tap plays the song you tapped.
