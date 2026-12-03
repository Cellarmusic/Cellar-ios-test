// iOS setup (safe to re-run). Run on a Mac with Xcode 26 and CocoaPods.
const { execSync } = require('child_process');
const fs = require('fs');
const path = require('path');

process.chdir(path.join(__dirname, '..'));
const run = c => { console.log('\n> ' + c); execSync(c, { stdio: 'inherit', shell: true }); };
const has = c => { try { execSync('command -v ' + c, { stdio: 'ignore', shell: '/bin/bash' }); return true; } catch { return false; } };

if (process.platform !== 'darwin') { console.error('iOS builds need a Mac with Xcode. Run this on your Mac.'); process.exit(1); }
if (!has('xcodebuild')) { console.error('Xcode not found. Install Xcode 26 from the App Store, open it once, then re-run.'); process.exit(1); }
if (!has('pod')) { console.error('CocoaPods not found. Install it:  brew install cocoapods   then re-run.'); process.exit(1); }

run('npm install');
if (!fs.existsSync('ios')) run('npx cap add ios');

// 1. Info.plist: background audio, Files app access, app name, arm64, no export-compliance prompt
const plist = path.join('ios', 'App', 'App', 'Info.plist');
const pb = c => execSync(`/usr/libexec/PlistBuddy -c "${c}" "${plist}"`, { stdio: ['ignore', 'pipe', 'ignore'] }).toString();
const exists = k => { try { pb('Print :' + k); return true; } catch { return false; } };
const setOrAdd = (k, type, v) => exists(k) ? pb(`Set :${k} ${v}`) : pb(`Add :${k} ${type} ${v}`);

if (exists('UIBackgroundModes')) pb('Delete :UIBackgroundModes');
pb('Add :UIBackgroundModes array');
pb('Add :UIBackgroundModes:0 string audio');
if (exists('UIRequiredDeviceCapabilities')) pb('Delete :UIRequiredDeviceCapabilities');
pb('Add :UIRequiredDeviceCapabilities array');
pb('Add :UIRequiredDeviceCapabilities:0 string arm64');
setOrAdd('CFBundleDisplayName', 'string', 'Cellar');
setOrAdd('UIFileSharingEnabled', 'bool', 'true');
setOrAdd('LSSupportsOpeningDocumentsInPlace', 'bool', 'true');
setOrAdd('ITSAppUsesNonExemptEncryption', 'bool', 'false');
console.log('Info.plist updated');

// 2. App icon + launch image
const xc = path.join('ios', 'App', 'App', 'Assets.xcassets');
fs.copyFileSync(path.join('ios-assets', 'AppIcon-512@2x.png'), path.join(xc, 'AppIcon.appiconset', 'AppIcon-512@2x.png'));
for (const n of ['splash-2732x2732.png', 'splash-2732x2732-1.png', 'splash-2732x2732-2.png'])
  fs.copyFileSync(path.join('ios-assets', 'splash-2732x2732.png'), path.join(xc, 'Splash.imageset', n));
const ls = path.join('ios', 'App', 'App', 'Base.lproj', 'LaunchScreen.storyboard');
let sb = fs.readFileSync(ls, 'utf8');
sb = sb.replace('<color key="backgroundColor" systemColor="systemBackgroundColor"/>',
  '<color key="backgroundColor" red="0.031" green="0.027" blue="0.024" alpha="1" colorSpace="custom" customColorSpace="sRGB"/>');
fs.writeFileSync(ls, sb);
console.log('Icon + launch screen installed');

// 3. Sync web files + plugin, install pods
run('npx cap sync ios');

// 4. Verify
const cfg = JSON.parse(fs.readFileSync(path.join('ios', 'App', 'App', 'capacitor.config.json'), 'utf8'));
if (!(cfg.packageClassList || []).includes('CellarStoragePlugin')) throw new Error('CellarStoragePlugin not registered');
if (!fs.readFileSync(path.join('ios', 'App', 'Podfile'), 'utf8').includes("pod 'CellarStorage'")) throw new Error('CellarStorage pod missing from Podfile');
console.log('\nOK - iOS project ready.\nNext: npx cap open ios  ->  App target > Signing & Capabilities > pick your Team  ->  Run');
