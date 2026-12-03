package app.cellar.player;

import android.app.Activity;
import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Build;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;

import androidx.activity.result.ActivityResult;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Folder access (Storage Access Framework) + a loopback HTTP server that streams
 * content:// documents with Range support, so <audio> and fetch() can read them.
 */
@CapacitorPlugin(name = "CellarStorage")
public class CellarStoragePlugin extends Plugin {
    private static final Pattern AUD = Pattern.compile("\\.(mp3|flac|wav|m4a|ogg|opus)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern RANGE = Pattern.compile("bytes=(\\d*)-(\\d*)");

    private ServerSocket server;
    private String token;

    private BroadcastReceiver mediaRx;

    @Override
    public void load() {
        mediaRx = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                String a = i.getAction();
                String act = PlaybackService.ACT_NEXT.equals(a) ? "next"
                        : PlaybackService.ACT_PREV.equals(a) ? "prev" : "toggle";
                JSObject o = new JSObject();
                o.put("action", act);
                notifyListeners("media", o);
            }
        };
        IntentFilter f = new IntentFilter();
        f.addAction(PlaybackService.ACT_TOGGLE);
        f.addAction(PlaybackService.ACT_NEXT);
        f.addAction(PlaybackService.ACT_PREV);
        ContextCompat.registerReceiver(getContext(), mediaRx, f, ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    @Override
    protected void handleOnDestroy() {
        try {
            if (mediaRx != null) getContext().unregisterReceiver(mediaRx);
        } catch (Exception ignored) {
        }
        super.handleOnDestroy();
    }

    // ---------- JS API ----------

    @PluginMethod
    public void media(PluginCall call) {
        try {
            String title = call.getString("title", "Cellar");
            String artist = call.getString("artist", "");
            boolean playing = call.getBoolean("playing", true);
            Intent i = new Intent(getContext(), PlaybackService.class);
            i.putExtra("title", title);
            i.putExtra("artist", artist);
            i.putExtra("playing", playing);
            ContextCompat.startForegroundService(getContext(), i);
            call.resolve();
        } catch (Exception e) {
            call.reject(String.valueOf(e.getMessage()));
        }
    }

    @PluginMethod
    public void notifPerm(PluginCall call) {
        try {
            if (Build.VERSION.SDK_INT >= 33
                    && ContextCompat.checkSelfPermission(getContext(), Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(getActivity(), new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1001);
            }
        } catch (Exception ignored) {
        }
        call.resolve();
    }

    @PluginMethod
    public void start(PluginCall call) {
        try {
            ensureServer();
            JSObject o = new JSObject();
            o.put("port", server.getLocalPort());
            o.put("token", token);
            call.resolve(o);
        } catch (Exception e) {
            call.reject(e.getMessage());
        }
    }

    @PluginMethod
    public void pickDir(PluginCall call) {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
            startActivityForResult(call, i, "pickDirResult");
        } catch (Exception e) {
            call.reject("Cannot open folder picker: " + e.getMessage());
        }
    }

    @ActivityCallback
    private void pickDirResult(PluginCall call, ActivityResult result) {
        if (call == null) return;
        try {
            if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null || result.getData().getData() == null) {
                call.resolve();
                return;
            }
            Uri u = result.getData().getData();
            ContentResolver cr = getContext().getContentResolver();
            try {
                cr.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception e) {
                cr.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
            JSObject o = new JSObject();
            o.put("uri", u.toString());
            call.resolve(o);
        } catch (Exception e) {
            call.reject("Folder permission failed: " + e.getMessage());
        }
    }

    @PluginMethod
    public void scan(PluginCall call) {
        final JSArray roots = call.getArray("roots");
        new Thread(() -> {
            try {
                JSArray out = new JSArray();
                for (int i = 0; i < roots.length(); i++) {
                    String r = roots.getString(i);
                    Uri tree = Uri.parse(r);
                    walk(tree, DocumentsContract.getTreeDocumentId(tree), r, out);
                }
                JSObject o = new JSObject();
                o.put("files", out);
                call.resolve(o);
            } catch (Exception e) {
                call.reject(String.valueOf(e.getMessage()));
            }
        }).start();
    }

    @PluginMethod
    public void delete(PluginCall call) {
        try {
            boolean ok = DocumentsContract.deleteDocument(getContext().getContentResolver(), Uri.parse(call.getString("uri")));
            if (ok) call.resolve(); else call.reject("Delete failed");
        } catch (Exception e) {
            call.reject(String.valueOf(e.getMessage()));
        }
    }

    private void walk(Uri tree, String docId, String root, JSArray out) {
        ContentResolver cr = getContext().getContentResolver();
        Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        try (Cursor c = cr.query(kids, new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE}, null, null, null)) {
            if (c == null) return;
            while (c.moveToNext()) {
                String id = c.getString(0), name = c.getString(1), mime = c.getString(2);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    walk(tree, id, root, out);
                } else if (name != null && AUD.matcher(name).find()) {
                    JSObject f = new JSObject();
                    f.put("uri", DocumentsContract.buildDocumentUriUsingTree(tree, id).toString());
                    f.put("name", name);
                    f.put("size", c.getLong(3));
                    f.put("root", root);
                    out.put(f);
                }
            }
        }
    }

    // ---------- loopback streaming server ----------

    private synchronized void ensureServer() throws IOException {
        if (server != null) return;
        token = UUID.randomUUID().toString().replace("-", "");
        server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Thread t = new Thread(() -> {
            while (!server.isClosed()) {
                try {
                    final Socket s = server.accept();
                    new Thread(() -> handle(s)).start();
                } catch (IOException e) {
                    break;
                }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    private void handle(Socket sock) {
        try (Socket s = sock) {
            s.setSoTimeout(15000);
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
            String line = in.readLine();
            if (line == null) return;
            String range = null, h;
            while ((h = in.readLine()) != null && !h.isEmpty()) {
                if (h.toLowerCase().startsWith("range:")) range = h.substring(6).trim();
            }
            OutputStream out = new BufferedOutputStream(s.getOutputStream());
            String[] parts = line.split(" ");
            if (parts.length < 2) return;
            if (parts[0].equals("OPTIONS")) { head(out, 204, "No Content", null, -1, null); out.flush(); return; }

            Uri req = Uri.parse("http://x" + parts[1]);
            List<String> seg = req.getPathSegments();
            String u = req.getQueryParameter("u");
            if (seg.size() < 2 || !seg.get(0).equals(token) || u == null) {
                head(out, 403, "Forbidden", null, -1, null); out.flush(); return;
            }

            Uri doc = Uri.parse(u);
            ContentResolver cr = getContext().getContentResolver();
            try (AssetFileDescriptor afd = cr.openAssetFileDescriptor(doc, "r")) {
                if (afd == null) { head(out, 404, "Not Found", null, -1, null); out.flush(); return; }
                long size = afd.getLength();
                if (size < 0) size = querySize(cr, doc);
                long a = 0, b = size - 1;
                int code = 200;
                String codeText = "OK", contentRange = null;
                if (range != null) {
                    Matcher m = RANGE.matcher(range);
                    if (m.find()) {
                        if (!m.group(1).isEmpty()) {
                            a = Long.parseLong(m.group(1));
                            if (!m.group(2).isEmpty()) b = Math.min(Long.parseLong(m.group(2)), size - 1);
                        } else if (!m.group(2).isEmpty()) {
                            a = Math.max(0, size - Long.parseLong(m.group(2)));
                        }
                        code = 206; codeText = "Partial Content";
                        contentRange = "bytes " + a + "-" + b + "/" + size;
                    }
                }
                head(out, code, codeText, mime(doc.toString()), b - a + 1, contentRange);
                InputStream is = afd.createInputStream();
                long skip = a;
                while (skip > 0) { long n = is.skip(skip); if (n <= 0) break; skip -= n; }
                byte[] buf = new byte[65536];
                long left = b - a + 1;
                while (left > 0) {
                    int n = is.read(buf, 0, (int) Math.min(buf.length, left));
                    if (n < 0) break;
                    out.write(buf, 0, n);
                    left -= n;
                }
                out.flush();
            }
        } catch (Exception ignored) {
            // client aborted (seek / skip) – nothing to do
        }
    }

    private long querySize(ContentResolver cr, Uri doc) {
        try (Cursor c = cr.query(doc, new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getLong(0);
        } catch (Exception ignored) { }
        return 0;
    }

    private String mime(String uri) {
        String l = Uri.decode(uri).toLowerCase();
        if (l.endsWith(".mp3")) return "audio/mpeg";
        if (l.endsWith(".flac")) return "audio/flac";
        if (l.endsWith(".wav")) return "audio/wav";
        if (l.endsWith(".m4a")) return "audio/mp4";
        if (l.endsWith(".ogg") || l.endsWith(".opus")) return "audio/ogg";
        return "application/octet-stream";
    }

    private void head(OutputStream out, int code, String text, String type, long len, String contentRange) throws IOException {
        StringBuilder sb = new StringBuilder("HTTP/1.1 ").append(code).append(' ').append(text).append("\r\n");
        if (type != null) sb.append("Content-Type: ").append(type).append("\r\n");
        sb.append("Accept-Ranges: bytes\r\n");
        sb.append("Access-Control-Allow-Origin: *\r\n");
        sb.append("Access-Control-Allow-Headers: Range\r\n");
        if (len >= 0) sb.append("Content-Length: ").append(len).append("\r\n");
        if (contentRange != null) sb.append("Content-Range: ").append(contentRange).append("\r\n");
        sb.append("Connection: close\r\n\r\n");
        out.write(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
    }
}
