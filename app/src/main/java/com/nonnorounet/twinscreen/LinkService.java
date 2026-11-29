package com.nonnorounet.twinscreen;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Toast;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Owns the connection for both roles.
 * HOST (phone): screen + sound capture, listens for one tablet, applies its touches.
 * JOIN (tablet): connects to the phone, feeds the video/sound players.
 */
public class LinkService extends Service implements ScreenStreamer.Out, AudioStreamer.Out {

    static final String ACTION_HOST = "com.nonnorounet.twinscreen.HOST";
    static final String ACTION_JOIN = "com.nonnorounet.twinscreen.JOIN";
    static final String ACTION_STOP = "com.nonnorounet.twinscreen.STOP";
    static final String EXTRA_CODE = "code", EXTRA_DATA = "data", EXTRA_HOST = "host", EXTRA_PIN = "pin";

    enum Role { NONE, HOST, JOIN }

    enum State { IDLE, WAITING, CONNECTING, CONNECTED }

    interface Listener { void onLinkChanged(); }

    interface VideoSink {
        void onVideoConfig(int w, int h, byte[] csd);
        void onVideoFrame(byte[] buf, int off, int len, boolean key);
    }

    private static final int NOTIF_ID = 1;
    private static final String CHANNEL = "link";
    private static volatile LinkService instance;
    private static final CopyOnWriteArraySet<Listener> listeners = new CopyOnWriteArraySet<>();
    static volatile String lastError;

    static LinkService get() { return instance; }
    static void addListener(Listener l) { listeners.add(l); }
    static void removeListener(Listener l) { listeners.remove(l); }

    final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService control = Executors.newSingleThreadExecutor();
    private final ExecutorService fileExec = Executors.newSingleThreadExecutor();
    private final SecureRandom rng = new SecureRandom();

    volatile Role role = Role.NONE;
    volatile State state = State.IDLE;
    volatile String pin = "", peerName = "", transfer = "", notice = "";

    // host
    private MediaProjection projection;
    private ScreenStreamer screen;
    private AudioStreamer audio;
    private volatile ServerSocket server;
    private NsdManager.RegistrationListener nsdReg;
    private int failures;
    private long lockedUntil;
    private boolean handshaking;
    private volatile boolean audioEnabled = true;

    // shared
    private volatile SecureChannel channel;
    private volatile Socket socket;
    private Files.Receiver receiver;
    private WifiManager.WifiLock wifiLock;
    private volatile boolean stopping;

    // join
    volatile int phoneW, phoneH;
    volatile float phonePpi;
    volatile boolean phoneControl, phoneAudio;
    volatile boolean listen = true;
    private volatile int videoW, videoH;
    private volatile byte[] csd;
    private volatile VideoSink sink;
    private AudioPlayer player;
    private FloatWindow floatWin;

    // ------------------------------------------------------------ lifecycle

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        L.load(this);
        receiver = new Files.Receiver(this);
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Twinscreen", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel(Files.CHANNEL, "Files", NotificationManager.IMPORTANCE_DEFAULT));
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            if (role == Role.NONE) stopSelf();
            return START_NOT_STICKY;
        }
        String a = intent.getAction();
        if (ACTION_STOP.equals(a)) {
            shutdown();
        } else if (role == Role.NONE && !stopping) {
            if (ACTION_HOST.equals(a)) startHost(intent);
            else if (ACTION_JOIN.equals(a)) startJoin(intent);
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        control.shutdownNow();
        fileExec.shutdownNow();
        changed();
        super.onDestroy();
    }

    void changed() {
        main.post(() -> { for (Listener l : listeners) l.onLinkChanged(); });
    }

    void toast(String msg) {
        main.post(() -> Toast.makeText(getApplicationContext(), msg, Toast.LENGTH_SHORT).show());
    }

    void setTransfer(String t) {
        transfer = t;
        changed();
    }

    // ------------------------------------------------------------ notification

    private Notification notification() {
        String text;
        if (role == Role.HOST) text = L.f("notif_host", pin);
        else if (state == State.CONNECTED) text = L.f("notif_join", peerName);
        else text = L.t("connecting");
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, LinkService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("Twinscreen")
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder((Icon) null,
                        L.t(role == Role.HOST ? "stop" : "disconnect"), stop).build())
                .build();
    }

    void updateNotification() {
        if (role == Role.NONE) return;
        try { getSystemService(NotificationManager.class).notify(NOTIF_ID, notification()); } catch (Exception ignored) { }
    }

    // ------------------------------------------------------------ host (phone)

    private void startHost(Intent i) {
        role = Role.HOST;
        lastError = null;
        notice = "";
        pin = String.format(Locale.ROOT, "%06d", rng.nextInt(1_000_000));
        try {
            startForeground(NOTIF_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } catch (Exception e) {
            fail(L.t("err_capture"));
            return;
        }
        try {
            int code = i.getIntExtra(EXTRA_CODE, 0);
            Intent data = i.getParcelableExtra(EXTRA_DATA);
            MediaProjectionManager mpm = getSystemService(MediaProjectionManager.class);
            projection = mpm.getMediaProjection(code, data);
            if (projection == null) throw new IllegalStateException();
            projection.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() { main.post(LinkService.this::shutdown); }
            }, main);
            screen = new ScreenStreamer(this, projection, this);
            screen.start();
        } catch (Exception e) {
            fail(L.t("err_capture"));
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            AudioStreamer a = new AudioStreamer(projection, this);
            if (a.start()) audio = a;
        }
        acquireWifiLock();
        state = State.WAITING;
        changed();
        new Thread(this::serverLoop, "tws-server").start();
    }

    private void serverLoop() {
        ServerSocket ss;
        try {
            ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress(Proto.PORT));
        } catch (IOException e) {
            main.post(() -> fail(L.t("err_port")));
            return;
        }
        server = ss;
        if (role != Role.HOST || stopping) {
            Io.close(ss);
            return;
        }
        main.post(this::registerNsd);
        while (!ss.isClosed()) {
            try {
                final Socket s = ss.accept();
                new Thread(() -> hostSession(s), "tws-host").start();
            } catch (IOException e) {
                break;
            }
        }
    }

    private void hostSession(Socket s) {
        boolean claimed = false, pakeStarted = false, authed = false;
        try {
            s.setTcpNoDelay(true);
            s.setSoTimeout(15000);
            DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream(), 1 << 16));
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream(), 1 << 16));
            if (in.readInt() != Proto.MAGIC) return;
            String name = in.readUTF();
            byte[] x = Io.readBytes(in, 1024);
            synchronized (this) {
                long now = SystemClock.elapsedRealtime();
                if (now < lockedUntil) {
                    out.writeInt(Proto.MAGIC);
                    out.writeByte(2);
                    out.writeInt((int) ((lockedUntil - now + 999) / 1000));
                    out.flush();
                    return;
                }
                if (channel != null || handshaking) {
                    out.writeInt(Proto.MAGIC);
                    out.writeByte(3);
                    out.flush();
                    return;
                }
                handshaking = true;
                claimed = true;
            }
            pakeStarted = true;
            Pake pk = new Pake(pin, false);
            Pake.Keys k = pk.finish(x);
            out.writeInt(Proto.MAGIC);
            out.writeByte(0);
            Io.writeBytes(out, pk.message());
            out.write(k.confirmServer);
            out.flush();
            byte[] cc = new byte[32];
            in.readFully(cc);
            if (!MessageDigest.isEqual(cc, k.confirmClient)) throw new IOException("pin");
            authed = true;
            synchronized (this) {
                failures = 0;
                handshaking = false;
                claimed = false;
            }
            s.setSoTimeout(8000);
            SecureChannel ch = new SecureChannel(in, out, k.s2c, k.c2s);
            socket = s;
            channel = ch;
            peerName = name;
            notice = "";
            state = State.CONNECTED;
            changed();
            main.post(this::updateNotification);
            sendHello();
            sendCaps();
            if (audio != null) send(Proto.AUDIO_CONFIG, new Io.Buf().i(AudioStreamer.RATE).b(AudioStreamer.CHANNELS).bytes());
            if (screen != null) screen.resend();
            startPinger(ch);
            readLoop(ch);
        } catch (Exception e) {
            if (pakeStarted && !authed) registerFailure();
        } finally {
            synchronized (this) {
                if (claimed) handshaking = false;
            }
            if (authed) {
                channel = null;
                socket = null;
                receiver.abortAll();
                if (role == Role.HOST) {
                    state = State.WAITING;
                    peerName = "";
                    transfer = "";
                }
                changed();
                main.post(this::updateNotification);
            }
            Io.close(s);
        }
    }

    private synchronized void registerFailure() {
        failures++;
        if (failures >= 3) {
            int shift = Math.min(failures - 3, 5);
            lockedUntil = SystemClock.elapsedRealtime() + (30_000L << shift);
        }
        notice = L.t("bad_attempt");
        changed();
    }

    private void registerNsd() {
        if (role != Role.HOST || stopping) return;
        try {
            NsdServiceInfo si = new NsdServiceInfo();
            String model = Build.MODEL == null ? "Phone" : Build.MODEL;
            si.setServiceName(model.length() > 40 ? model.substring(0, 40) : model);
            si.setServiceType(Proto.NSD_TYPE);
            si.setPort(Proto.PORT);
            nsdReg = new NsdManager.RegistrationListener() {
                @Override public void onRegistrationFailed(NsdServiceInfo s, int e) { }
                @Override public void onUnregistrationFailed(NsdServiceInfo s, int e) { }
                @Override public void onServiceRegistered(NsdServiceInfo s) { }
                @Override public void onServiceUnregistered(NsdServiceInfo s) { }
            };
            getSystemService(NsdManager.class).registerService(si, NsdManager.PROTOCOL_DNS_SD, nsdReg);
        } catch (Exception e) {
            nsdReg = null;
        }
    }

    private void unregisterNsd() {
        if (nsdReg == null) return;
        try { getSystemService(NsdManager.class).unregisterService(nsdReg); } catch (Exception ignored) { }
        nsdReg = null;
    }

    private void sendHello() {
        ScreenStreamer sc = screen;
        if (sc == null) return;
        String model = Build.MODEL == null ? "Phone" : Build.MODEL;
        send(Proto.HELLO, new Io.Buf().i(sc.realW).i(sc.realH).f(sc.ppi).s(model).bytes());
    }

    private void sendCaps() {
        send(Proto.CAPS, new byte[]{(byte) (TouchInjectService.isOn() ? 1 : 0), (byte) (audio != null ? 1 : 0)});
    }

    void sendCapsAsync() {
        if (role != Role.HOST) return;
        try { control.execute(this::sendCaps); } catch (Exception ignored) { }
        changed();
    }

    boolean hasAudio() {
        return role == Role.HOST ? audio != null : phoneAudio;
    }

    // ScreenStreamer.Out
    @Override public void onConfig(int w, int h, byte[] c) {
        send(Proto.VIDEO_CONFIG, new Io.Buf().i(w).i(h).raw(c).bytes());
    }

    @Override public void onFrame(byte[] body) {
        send(Proto.VIDEO_FRAME, body);
    }

    @Override public void onScreenSize() {
        sendHello();
    }

    // AudioStreamer.Out
    @Override public void onAudio(byte[] pcm) {
        if (audioEnabled) send(Proto.AUDIO_DATA, pcm);
    }

    // ------------------------------------------------------------ join (tablet)

    private void startJoin(Intent i) {
        role = Role.JOIN;
        lastError = null;
        final String host = i.getStringExtra(EXTRA_HOST);
        final String p = i.getStringExtra(EXTRA_PIN);
        state = State.CONNECTING;
        try {
            startForeground(NOTIF_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        } catch (Exception e) {
            fail(L.t("err_connect"));
            return;
        }
        acquireWifiLock();
        changed();
        new Thread(() -> joinSession(host, p), "tws-join").start();
    }

    private void joinSession(String host, String p) {
        Socket s = new Socket();
        String err = L.t("err_connect");
        try {
            socket = s;
            s.connect(new InetSocketAddress(host, Proto.PORT), 6000);
            s.setTcpNoDelay(true);
            s.setSoTimeout(20000);
            DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream(), 1 << 16));
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream(), 1 << 16));
            Pake pk = new Pake(p, true);
            out.writeInt(Proto.MAGIC);
            out.writeUTF(Build.MODEL == null ? "Tablet" : Build.MODEL);
            Io.writeBytes(out, pk.message());
            out.flush();
            if (in.readInt() != Proto.MAGIC) throw new IOException("magic");
            int st = in.readUnsignedByte();
            if (st == 2) {
                err = L.f("err_locked", in.readInt());
                throw new IOException("locked");
            }
            if (st == 3) {
                err = L.t("err_busy");
                throw new IOException("busy");
            }
            if (st != 0) throw new IOException("status");
            byte[] y = Io.readBytes(in, 1024);
            byte[] sc = new byte[32];
            in.readFully(sc);
            Pake.Keys k = pk.finish(y);
            if (!MessageDigest.isEqual(sc, k.confirmServer)) {
                err = L.t("err_pin");
                throw new IOException("pin");
            }
            out.write(k.confirmClient);
            out.flush();
            err = L.t("err_lost");
            s.setSoTimeout(8000);
            SecureChannel ch = new SecureChannel(in, out, k.c2s, k.s2c);
            channel = ch;
            state = State.CONNECTED;
            changed();
            main.post(this::updateNotification);
            startPinger(ch);
            readLoop(ch);
        } catch (Exception ignored) {
        } finally {
            channel = null;
            Io.close(s);
            receiver.abortAll();
            final String msg = err;
            main.post(() -> {
                if (role == Role.JOIN && !stopping) {
                    lastError = msg;
                    shutdown();
                }
            });
        }
    }

    void attachSink(VideoSink s) {
        sink = s;
        byte[] c = csd;
        if (c != null) s.onVideoConfig(videoW, videoH, c);
        sendAsync(Proto.REQ_KEYFRAME, Io.EMPTY);
    }

    void detachSink(VideoSink s) {
        if (sink == s) sink = null;
    }

    int videoW() { return videoW; }

    int videoH() { return videoH; }

    void setListen(boolean on) {
        listen = on;
        sendAsync(Proto.AUDIO_ENABLE, new byte[]{(byte) (on ? 1 : 0)});
        changed();
    }

    void sendKey(int code) {
        sendAsync(Proto.KEY, new byte[]{(byte) code});
    }

    /** Main thread. Shows the floating mirror window (overlay permission must be granted). */
    void openFloat() {
        if (role != Role.JOIN) return;
        if (floatWin == null) floatWin = new FloatWindow(this);
        floatWin.open();
    }

    /** Main thread. */
    void closeFloat() {
        FloatWindow f = floatWin;
        floatWin = null;
        if (f != null) f.close();
    }

    private synchronized void startPlayer(int rate, int ch) {
        if (player != null) player.release();
        try {
            player = new AudioPlayer(rate, ch);
        } catch (Exception e) {
            player = null;
        }
    }

    // ------------------------------------------------------------ shared

    private void readLoop(SecureChannel ch) throws IOException {
        while (true) handle(ch.read());
    }

    private void handle(byte[] f) throws IOException {
        if (f.length == 0) return;
        byte type = f[0];
        switch (type) {
            case Proto.PING:
                return;
            case Proto.BYE:
                throw new EOFException();
            case Proto.FILE_START:
            case Proto.FILE_CHUNK:
            case Proto.FILE_END:
            case Proto.FILE_CANCEL:
                receiver.handle(type, f);
                return;
            default:
                if (role == Role.HOST) handleHost(type, f);
                else handleJoin(type, f);
        }
    }

    private void handleHost(byte type, byte[] f) throws IOException {
        switch (type) {
            case Proto.TOUCH: {
                DataInputStream d = Io.in(f);
                final int action = d.readByte();
                final int changedId = d.readByte();
                int n = d.readByte();
                if (n < 1 || n > 10) return;
                final int[] ids = new int[n];
                final float[] xs = new float[n], ys = new float[n];
                for (int i = 0; i < n; i++) {
                    ids[i] = d.readByte();
                    xs[i] = d.readFloat();
                    ys[i] = d.readFloat();
                }
                main.post(() -> {
                    TouchInjectService t = TouchInjectService.get();
                    if (t != null) t.onRemoteTouch(action, changedId, ids, xs, ys);
                });
                return;
            }
            case Proto.KEY: {
                if (f.length < 2) return;
                final int code = f[1];
                main.post(() -> {
                    TouchInjectService t = TouchInjectService.get();
                    if (t != null) t.onRemoteKey(code);
                });
                return;
            }
            case Proto.REQ_KEYFRAME:
                if (screen != null) screen.requestKeyFrame();
                return;
            case Proto.AUDIO_ENABLE:
                if (f.length >= 2) audioEnabled = f[1] != 0;
                return;
            default:
        }
    }

    private void handleJoin(byte type, byte[] f) throws IOException {
        switch (type) {
            case Proto.HELLO: {
                DataInputStream d = Io.in(f);
                phoneW = d.readInt();
                phoneH = d.readInt();
                phonePpi = d.readFloat();
                peerName = d.readUTF();
                changed();
                main.post(this::updateNotification);
                return;
            }
            case Proto.CAPS:
                if (f.length >= 3) {
                    phoneControl = f[1] != 0;
                    phoneAudio = f[2] != 0;
                    changed();
                }
                return;
            case Proto.VIDEO_CONFIG: {
                DataInputStream d = Io.in(f);
                int w = d.readInt();
                int h = d.readInt();
                byte[] c = Arrays.copyOfRange(f, 9, f.length);
                videoW = w;
                videoH = h;
                csd = c;
                VideoSink s = sink;
                if (s != null) s.onVideoConfig(w, h, c);
                changed();
                return;
            }
            case Proto.VIDEO_FRAME: {
                VideoSink s = sink;
                if (s != null && f.length > 2) s.onVideoFrame(f, 2, f.length - 2, f[1] != 0);
                return;
            }
            case Proto.AUDIO_CONFIG: {
                DataInputStream d = Io.in(f);
                int rate = d.readInt();
                int ch = d.readByte();
                startPlayer(rate, ch);
                return;
            }
            case Proto.AUDIO_DATA: {
                AudioPlayer p = player;
                if (p != null && listen) p.write(f, 1, f.length - 1);
                return;
            }
            default:
        }
    }

    /** Sends on the calling thread (never the main thread). */
    boolean send(byte type, byte[] body) {
        SecureChannel ch = channel;
        if (ch == null) return false;
        try {
            ch.send(type, body);
            return true;
        } catch (IOException e) {
            Io.close(socket);
            return false;
        }
    }

    /** Safe from the main thread; keeps order. */
    void sendAsync(byte type, byte[] body) {
        try {
            control.execute(() -> send(type, body));
        } catch (Exception ignored) {
        }
    }

    void sendFiles(final List<Uri> uris, final Runnable done) {
        try {
            fileExec.execute(() -> {
                boolean ok = Files.send(this, uris);
                main.post(() -> {
                    if (!ok) setTransfer(L.t("send_failed"));
                    Toast.makeText(getApplicationContext(), transfer, Toast.LENGTH_SHORT).show();
                    if (done != null) done.run();
                });
            });
        } catch (Exception e) {
            if (done != null) done.run();
        }
    }

    private void startPinger(final SecureChannel ch) {
        Thread t = new Thread(() -> {
            while (channel == ch) {
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException e) {
                    return;
                }
                if (channel != ch) return;
                if (!send(Proto.PING, Io.EMPTY)) return;
            }
        }, "tws-ping");
        t.setDaemon(true);
        t.start();
    }

    private void acquireWifiLock() {
        try {
            WifiManager wm = getApplicationContext().getSystemService(WifiManager.class);
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "twinscreen");
            wifiLock.setReferenceCounted(false);
            wifiLock.acquire();
        } catch (Exception e) {
            wifiLock = null;
        }
    }

    private void fail(String msg) {
        lastError = msg;
        shutdown();
    }

    /** Main thread. */
    void shutdown() {
        if (stopping) return;
        stopping = true;
        final Socket s = socket;
        final ServerSocket ss = server;
        final SecureChannel ch = channel;
        new Thread(() -> {
            if (ch != null) {
                try { ch.send(Proto.BYE, Io.EMPTY); } catch (Exception ignored) { }
            }
            Io.close(s);
            Io.close(ss);
        }, "tws-close").start();
        unregisterNsd();
        closeFloat();
        if (screen != null) screen.stop();
        if (audio != null) audio.stop();
        if (projection != null) {
            MediaProjection p = projection;
            projection = null;
            try { p.stop(); } catch (Exception ignored) { }
        }
        synchronized (this) {
            if (player != null) {
                player.release();
                player = null;
            }
        }
        receiver.abortAll();
        try { if (wifiLock != null) wifiLock.release(); } catch (Exception ignored) { }
        role = Role.NONE;
        state = State.IDLE;
        sink = null;
        try { stopForeground(STOP_FOREGROUND_REMOVE); } catch (Exception ignored) { }
        stopSelf();
        changed();
    }
}
