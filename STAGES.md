# Cellar for iOS — plan with no Apple devices, no paid account

The iOS code (Swift plugin in `plugins/cellar-storage`, `scripts/setup-ios.js`) was written but never compiled.
Everything below is free: GitHub Actions' macOS runner does the building, a simulator does the first test,
and a friend's iPhone does the real test using a free Apple ID.

Status key: ✅ done · 🔄 in progress · ⏳ not started

| Stage | What | Status |
|---|---|---|
| 1 | Repo + CI | ✅ |
| 2 | Fix compile errors | ✅ none: first run green |
| 3 | Check simulator screenshots | 🔄 app launches without crashing; screenshots still to review |
| 4 | Friend sideloads the .ipa and tests on a real iPhone | 🔄 iOS 1.0.0 beta published, waiting for the friend's test |
| 5 | Fixes from the real-device test | ⏳ |

---

## Stage 1 — Repo + CI ✅
- Repo: https://github.com/Cellarmusic/Cellar-ios-test
- Workflow: `.github/workflows/ios-build.yml`, runs on every push (or by hand: Actions tab → iOS build → Run workflow).
- Each run:
  1. `npm run setup:ios` (creates `ios/`, Info.plist background audio, icon, launch screen, `cap sync`).
  2. Simulator build (Debug, `iphonesimulator`).
  3. Unsigned iPhone build (Release, `iphoneos`, `CODE_SIGNING_ALLOWED=NO`) → `Payload/App.app` zipped as `Cellar-unsigned.ipa`.
  4. Boots the newest iPhone simulator, installs and launches `app.cellar.player`, takes screenshots at 5 s and 20 s,
     and **fails the run if the app crashed** (process gone or a crash report present).
- Artifacts (bottom of the run page, kept 90 days):
  - `Cellar-iOS-unsigned-ipa` → the .ipa for Stage 4
  - `Cellar-iOS-simulator` → `App.app` for the simulator
  - `Cellar-iOS-screenshots-and-logs` → screenshots, app log, crash reports, full build logs

Progress:
- [x] Workflow moved to `.github/workflows/` and extended (ipa + simulator run)
- [x] Pushed to `main`
- [x] First run finished: green (2026-12-03, commit bfc5366, run https://github.com/Cellarmusic/Cellar-ios-test/actions/runs/47148021566)

## Stage 2 — Fix compile errors ✅
- Open the failed run → the red step → search the log for `error:` (or download `build-sim.log` / `build-device.log`
  from the screenshots-and-logs artifact).
- Likely spots: `CellarStoragePlugin.swift` (never compiled), the podspec, `setup-ios.js` (PlistBuddy / file paths,
  Xcode version on the runner).
- Paste the errors to Claude, fix, push, repeat until both builds are green.

Progress:
- [x] Simulator build green (first try)
- [x] iPhone (unsigned) build green (first try)

## Stage 3 — Check the simulator screenshots 🔄
- Download `Cellar-iOS-screenshots-and-logs` and look at `01-after-5s.png` and `02-after-20s.png`.
- Also usable interactively: upload `Cellar-simulator.zip` (inside the Cellar-iOS-simulator artifact) to appetize.io.
- Expect: Cellar's UI with the bottom tab bar, not a white/black screen or the launch image stuck.
- A blank screen usually means a JS error: check `sim-app.log`.
- The simulator can't test folder picking with real music or locked-screen audio; that's Stage 4.

Progress:
- [x] App launches without crashing (CI crash check passed)
- [ ] Screenshot shows the real UI

## Stage 4 — Real iPhone via a friend (free Apple ID) ⏳
What the friend needs: an iPhone, a Windows PC or Mac, a cable, and a free Apple ID (theirs or a new throwaway one).

1. Send them the release: https://github.com/Cellarmusic/Cellar/releases/tag/ios-1.0.0 (`Cellar-iOS-1.0.0.ipa`, from run 47171231613 / commit a40f81d). The install steps are in the release notes and the Cellar README.
2. They install **Sideloadly** (Windows/Mac) — or **AltStore** (AltServer on the PC + AltStore on the phone).
3. Plug in the iPhone, drop the .ipa into Sideloadly, sign in with the Apple ID, Start.
   (Sideloadly signs it with a free personal certificate.)
4. On the iPhone: Settings → General → VPN & Device Management → trust the developer profile.
   On iOS 16+ also turn on Settings → Privacy & Security → **Developer Mode** (phone restarts).
5. Limits of a free Apple ID: the app **expires after 7 days** (re-sign with Sideloadly/AltStore to refresh;
   AltStore can do it automatically over Wi-Fi), max 3 sideloaded apps, 10 app IDs per week.

Test checklist (friend reports back with screenshots / screen recordings):
- [ ] **Folder scan**: pick a music folder (On My iPhone → Cellar, or iCloud Drive with downloaded files);
      tracks appear with titles, artists, artwork; restart the app — folder is still there.
- [ ] **Playback**: mp3, flac, m4a, wav play; seek works; next/previous; shuffle/repeat.
- [ ] **Locked-screen playback**: lock the phone mid-song — keeps playing, goes to the next track,
      lock screen / Control Center shows title + artwork and the play/pause/next buttons work.
- [ ] **Touch layout**: tab bar, mini player, full-screen player (swipe up/down), long-press action sheet,
      nothing hidden under the notch / home indicator, scrolling feels right.
- [ ] Anything else odd (slow first scan, heat, battery).

## Stage 5 — Fixes ⏳
- Turn each Stage 4 failure into a fix, push, wait for green CI, send the new .ipa, friend re-tests that item.
- Track them here:

| # | Problem | Fix | Re-tested |
|---|---|---|---|
| 1 | (Appetize) Header pushed down under the notch: top safe area applied twice | `#app` top padding removed on mobile; header keeps it | ✅ |
| 2 | (Appetize) Search text looked off-center: magnifier icon hidden behind the glass input | Icon raised above the input | ✅ |
| 3 | (Appetize) Settings button had no box, unlike the menu button | Same glass box as the menu button | ✅ |
| 4 | (Appetize) "Nothing here yet." stuck to the bottom of the empty-library card | Spacing + centered | ✅ |
| 5 | (Appetize, iOS 18.2 and older) Whole page a few px wider than the screen: header shifted left, settings button cut off. Fine on iOS 26 | Native web-view scrolling off (`ios.scrollEnabled: false`), page clipped to screen width | ⏳ check on iOS 18 |
| 6 | Feature: "Match UI style" visualizer (from the PC app) | New option in Settings › Visualizer; works on Now Playing, player bar and preview | ⏳ |
