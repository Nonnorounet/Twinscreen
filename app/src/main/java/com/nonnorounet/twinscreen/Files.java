package com.nonnorounet.twinscreen;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.List;

/** File sharing in both directions. Received files land in Downloads/Twinscreen. */
final class Files {
    private Files() {}

    private static final int CHUNK = 64 * 1024;
    private static final SecureRandom RNG = new SecureRandom();
    static final String CHANNEL = "files";

    /** Blocking; run off the main thread. */
    static boolean send(LinkService svc, List<Uri> uris) {
        ContentResolver cr = svc.getContentResolver();
        for (Uri u : uris) {
            String name = "file";
            long size = -1;
            try (Cursor c = cr.query(u, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni);
                    int si = c.getColumnIndex(OpenableColumns.SIZE);
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si);
                }
            } catch (Exception ignored) {
            }
            String mime = cr.getType(u);
            if (mime == null) mime = "application/octet-stream";
            long id = RNG.nextLong();
            if (!svc.send(Proto.FILE_START, new Io.Buf().l(id).l(size).s(name).s(mime).bytes())) return false;
            try (InputStream in = cr.openInputStream(u)) {
                if (in == null) throw new IOException("no stream");
                byte[] buf = new byte[CHUNK];
                long sent = 0;
                int lastPct = -1;
                int n;
                while ((n = in.read(buf)) > 0) {
                    byte[] body = new byte[8 + n];
                    Io.putLong(body, 0, id);
                    System.arraycopy(buf, 0, body, 8, n);
                    if (!svc.send(Proto.FILE_CHUNK, body)) return false;
                    sent += n;
                    if (size > 0) {
                        int pct = (int) (sent * 100 / size);
                        if (pct / 5 != lastPct / 5) {
                            lastPct = pct;
                            svc.setTransfer(L.f("sending", name, pct));
                        }
                    }
                }
            } catch (Exception e) {
                svc.send(Proto.FILE_CANCEL, new Io.Buf().l(id).bytes());
                return false;
            }
            if (!svc.send(Proto.FILE_END, new Io.Buf().l(id).bytes())) return false;
            svc.setTransfer(L.f("sent", name));
        }
        return true;
    }

    /** Receiving side, fed from the connection's reader thread. */
    static final class Receiver {
        private static final class Incoming {
            Uri uri;
            OutputStream out;
            String name, mime;
            long size, got;
            int pct = -1;
        }

        private final LinkService svc;
        private final HashMap<Long, Incoming> map = new HashMap<>();

        Receiver(LinkService svc) {
            this.svc = svc;
        }

        synchronized void handle(byte type, byte[] f) {
            ContentResolver cr = svc.getContentResolver();
            try {
                if (type == Proto.FILE_START) {
                    DataInputStream d = Io.in(f);
                    long id = d.readLong();
                    long size = d.readLong();
                    String name = safeName(d.readUTF());
                    String mime = d.readUTF();
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                    v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                    v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Twinscreen");
                    v.put(MediaStore.MediaColumns.IS_PENDING, 1);
                    Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                    if (uri == null) return;
                    Incoming x = new Incoming();
                    x.uri = uri;
                    x.out = cr.openOutputStream(uri);
                    x.name = name;
                    x.mime = mime;
                    x.size = size;
                    if (x.out == null) {
                        cr.delete(uri, null, null);
                        return;
                    }
                    map.put(id, x);
                } else if (type == Proto.FILE_CHUNK) {
                    Incoming x = map.get(Io.getLong(f, 1));
                    if (x == null) return;
                    int len = f.length - 9;
                    x.out.write(f, 9, len);
                    x.got += len;
                    if (x.size > 0) {
                        int pct = (int) (x.got * 100 / x.size);
                        if (pct / 5 != x.pct / 5) {
                            x.pct = pct;
                            svc.setTransfer(L.f("receiving", x.name, pct));
                        }
                    }
                } else if (type == Proto.FILE_END) {
                    Incoming x = map.remove(Io.getLong(f, 1));
                    if (x == null) return;
                    x.out.close();
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.MediaColumns.IS_PENDING, 0);
                    cr.update(x.uri, v, null, null);
                    String msg = L.f("received", x.name);
                    svc.setTransfer(msg);
                    svc.toast(msg);
                    notifyReceived(x, msg);
                } else if (type == Proto.FILE_CANCEL) {
                    Incoming x = map.remove(Io.getLong(f, 1));
                    if (x != null) discard(x);
                    svc.setTransfer(L.t("send_failed"));
                }
            } catch (Exception ignored) {
            }
        }

        synchronized void abortAll() {
            for (Incoming x : map.values()) discard(x);
            map.clear();
        }

        private void discard(Incoming x) {
            Io.close(x.out);
            try { svc.getContentResolver().delete(x.uri, null, null); } catch (Exception ignored) { }
        }

        private void notifyReceived(Incoming x, String msg) {
            try {
                Intent view = new Intent(Intent.ACTION_VIEW)
                        .setDataAndType(x.uri, x.mime)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                int nid = RNG.nextInt(1_000_000) + 100;
                PendingIntent pi = PendingIntent.getActivity(svc, nid, view, PendingIntent.FLAG_IMMUTABLE);
                Notification n = new Notification.Builder(svc, CHANNEL)
                        .setSmallIcon(R.drawable.ic_stat)
                        .setContentTitle("Twinscreen")
                        .setContentText(msg)
                        .setContentIntent(pi)
                        .setAutoCancel(true)
                        .build();
                svc.getSystemService(NotificationManager.class).notify(nid, n);
            } catch (Exception ignored) {
            }
        }

        private static String safeName(String s) {
            String r = s == null ? "" : s.replaceAll("[\\\\/:*?\"<>|\\u0000]", "_").trim();
            if (r.isEmpty() || r.equals(".") || r.equals("..")) r = "file";
            return r.length() > 120 ? r.substring(r.length() - 120) : r;
        }
    }
}
