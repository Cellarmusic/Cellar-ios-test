// One-time (and safe to re-run) setup. Works on Windows, macOS and Linux.
const { execSync } = require('child_process');
const fs = require('fs');
const path = require('path');

process.chdir(path.join(__dirname, '..'));
const run = c => { console.log('\n> ' + c); execSync(c, { stdio: 'inherit', shell: true }); };

run('npm install');
if (!fs.existsSync('android')) run('npx cap add android');

// 1. Plugin files -> the app's package folder
const javaRoot = path.join('android', 'app', 'src', 'main', 'java');
const dest = path.join(javaRoot, 'app', 'cellar', 'player');
fs.mkdirSync(dest, { recursive: true });
for (const f of fs.readdirSync('android-src').filter(f => f.endsWith('.java'))) {
  fs.copyFileSync(path.join('android-src', f), path.join(dest, f));
  console.log('Installed ' + f);
}

// 2. Remove any other MainActivity.java (would clash with ours)
(function walk(d) {
  for (const e of fs.readdirSync(d, { withFileTypes: true })) {
    const p = path.join(d, e.name);
    if (e.isDirectory()) walk(p);
    else if (e.name === 'MainActivity.java' && path.resolve(path.dirname(p)) !== path.resolve(dest)) {
      fs.unlinkSync(p); console.log('Removed duplicate ' + p);
    }
  }
})(javaRoot);

// 3. Manifest: allow the local 127.0.0.1 audio server
const mf = path.join('android', 'app', 'src', 'main', 'AndroidManifest.xml');
let x = fs.readFileSync(mf, 'utf8');
if (!x.includes('usesCleartextTraffic')) {
  x = x.replace('<application', '<application android:usesCleartextTraffic="true"');
  fs.writeFileSync(mf, x);
  console.log('Enabled cleartext traffic in manifest');
}

if (!x.includes('android.permission.VIBRATE')) {
  x = x.replace('</manifest>', '    <uses-permission android:name="android.permission.VIBRATE" />\n</manifest>');
  fs.writeFileSync(mf, x);
  console.log('Added vibrate permission');
}

x = fs.readFileSync(mf, 'utf8');
for (const perm of ['FOREGROUND_SERVICE', 'FOREGROUND_SERVICE_MEDIA_PLAYBACK', 'WAKE_LOCK', 'POST_NOTIFICATIONS']) {
  if (!x.includes('android.permission.' + perm + '"')) {
    x = x.replace('</manifest>', '    <uses-permission android:name="android.permission.' + perm + '" />\n</manifest>');
    console.log('Added permission ' + perm);
  }
}
if (!x.includes('.PlaybackService')) {
  x = x.replace('</application>', '    <service android:name="app.cellar.player.PlaybackService" android:exported="false" android:foregroundServiceType="mediaPlayback" />\n    </application>');
  console.log('Registered PlaybackService');
}
fs.writeFileSync(mf, x);

// 4. Verify
const ma = fs.readFileSync(path.join(dest, 'MainActivity.java'), 'utf8');
if (!/registerPlugin\(\s*CellarStoragePlugin\.class\s*\)/.test(ma)) throw new Error('MainActivity does not register the plugin');
if (!fs.existsSync(path.join(dest, 'CellarStoragePlugin.java'))) throw new Error('CellarStoragePlugin.java missing');
if (!fs.existsSync(path.join(dest, 'PlaybackService.java'))) throw new Error('PlaybackService.java missing');

run('npx cap sync android');
console.log('\nOK - plugin installed and verified.\nNext: npx cap open android  ->  Build > Clean Project  ->  Run');
