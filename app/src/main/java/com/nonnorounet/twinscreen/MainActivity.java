package com.nonnorounet.twinscreen;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class MainActivity extends Activity implements LinkService.Listener {

    private static final int REQ_PERMS = 1, REQ_CAPTURE = 2, REQ_FILES = 3;

    private LinearLayout box;
    private SharedPreferences prefs;
    private boolean joinScreen;
    private String lastKey = "";
    private TextView transferView, noticeView;
    private LinearLayout nearbyBox;
    private EditText addrEdit;
    private Net.Discovery discovery;
    private String hostText = "", pinText = "";
    private boolean autoOpened;
    private int accent, errorColor;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        L.load(this);
        prefs = getSharedPreferences("tws", MODE_PRIVATE);
        hostText = prefs.getString("lastHost", "");
        if (saved != null) joinScreen = saved.getBoolean("join");
        accent = Ui.attrColor(this, android.R.attr.colorAccent, 0xFF2E7D6B);
        errorColor = Ui.attrColor(this, android.R.attr.colorError, 0xFFB3261E);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(box);
        Ui.fitInsets(scroll, Ui.dp(this, 20));
        setContentView(scroll);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("join", joinScreen);
    }

    @Override
    protected void onResume() {
        super.onResume();
        LinkService.addListener(this);
        LinkService s = LinkService.get();
        if (s != null && s.role == LinkService.Role.HOST) s.sendCapsAsync();
        lastKey = "";
        refresh();
    }

    @Override
    protected void onPause() {
        super.onPause();
        LinkService.removeListener(this);
        stopDiscovery();
        lastKey = "";
    }

    @Override
    public void onLinkChanged() {
        refresh();
    }

    // ------------------------------------------------------------------ render

    private void refresh() {
        LinkService s = LinkService.get();
        LinkService.Role role = s == null ? LinkService.Role.NONE : s.role;
        LinkService.State st = s == null ? LinkService.State.IDLE : s.state;

        if (role == LinkService.Role.JOIN && st == LinkService.State.CONNECTED && !autoOpened) {
            autoOpened = true;
            startActivity(new Intent(this, MirrorActivity.class));
        }
        if (role != LinkService.Role.JOIN) autoOpened = false;

        String key = L.lang + role + st + joinScreen + LinkService.lastError + TouchInjectService.isOn()
                + (s != null ? s.peerName + s.hasAudio() + s.pin : "");
        if (!key.equals(lastKey)) {
            lastKey = key;
            build(s, role, st);
        }
        if (transferView != null) transferView.setText(s != null ? s.transfer : "");
        if (noticeView != null) noticeView.setText(s != null ? s.notice : "");
    }

    private void build(LinkService s, LinkService.Role role, LinkService.State st) {
        box.removeAllViews();
        transferView = null;
        noticeView = null;
        nearbyBox = null;
        header();
        if (role == LinkService.Role.HOST) {
            stopDiscovery();
            hostPanel(s);
        } else if (role == LinkService.Role.JOIN) {
            stopDiscovery();
            joinPanel(s, st);
        } else if (joinScreen) {
            joinSetup();
        } else {
            stopDiscovery();
            home();
        }
    }

    private void header() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Ui.text(this, "Twinscreen", 26, true);
        row.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        row.addView(langChip("EN", "en"));
        row.addView(Ui.small(this, "|"));
        row.addView(langChip("FR", "fr"));
        box.addView(row);
    }

    private TextView langChip(String label, String code) {
        boolean on = code.equals(L.lang);
        TextView t = Ui.text(this, label, 15, on);
        int p = Ui.dp(this, 10);
        t.setPadding(p, p, p, p);
        if (on) t.setTextColor(accent);
        else t.setTextColor(Ui.attrColor(this, android.R.attr.textColorSecondary, 0xFF888888));
        t.setOnClickListener(v -> {
            L.set(this, code);
            LinkService s = LinkService.get();
            if (s != null) s.updateNotification();
            lastKey = "";
            refresh();
        });
        return t;
    }

    private void home() {
        box.addView(Ui.text(this, L.t("which"), 18, false), Ui.full(this, 24));
        box.addView(Ui.bigButton(this, L.t("role_phone"), v -> startPhone()), Ui.full(this, 12));
        box.addView(Ui.bigButton(this, L.t("role_tablet"), v -> {
            joinScreen = true;
            lastKey = "";
            refresh();
        }), Ui.full(this, 8));
        addError();
        box.addView(Ui.small(this, L.t("net_hint")), Ui.full(this, 20));
    }

    private void addError() {
        String e = LinkService.lastError;
        if (e != null && !e.isEmpty()) {
            TextView t = Ui.text(this, e, 15, true);
            t.setTextColor(errorColor);
            box.addView(t, Ui.full(this, 12));
        }
    }

    private void hostPanel(LinkService s) {
        boolean connected = s.state == LinkService.State.CONNECTED;
        box.addView(Ui.text(this, connected ? L.f("connected_to", s.peerName) : L.t("waiting"), 18, true), Ui.full(this, 16));

        if (!connected) {
            box.addView(Ui.small(this, L.t("pin")), Ui.full(this, 12));
            String p = s.pin.length() == 6 ? s.pin.substring(0, 3) + " " + s.pin.substring(3) : s.pin;
            TextView pin = Ui.text(this, p, 54, true);
            pin.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
            pin.setTextColor(accent);
            pin.setLetterSpacing(0.06f);
            box.addView(pin);
            List<String> ips = Net.localIps();
            if (!ips.isEmpty()) box.addView(Ui.text(this, L.t("address") + String.join("  ·  ", ips), 16, false));
            box.addView(Ui.small(this, L.t("host_hint")), Ui.full(this, 8));
            box.addView(Ui.small(this, L.t("net_hint")), Ui.full(this, 4));
        }

        noticeView = Ui.text(this, "", 15, true);
        noticeView.setTextColor(errorColor);
        box.addView(noticeView, Ui.full(this, 8));

        if (TouchInjectService.isOn()) {
            box.addView(Ui.text(this, L.t("touch_on"), 15, false), Ui.full(this, 8));
        } else {
            box.addView(Ui.button(this, L.t("enable_touch"), v -> {
                try {
                    startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                } catch (ActivityNotFoundException ignored) {
                }
            }), Ui.full(this, 8));
            box.addView(Ui.small(this, L.t("touch_hint")));
        }
        box.addView(Ui.text(this, s.hasAudio() ? L.t("audio_on") : L.t("audio_off"), 15, false), Ui.full(this, 4));

        transferView = Ui.text(this, "", 15, false);
        box.addView(transferView, Ui.full(this, 8));

        if (connected) box.addView(Ui.button(this, L.t("send_files"), v -> pickFiles()), Ui.full(this, 8));
        box.addView(Ui.button(this, L.t("hotspot"), v -> openHotspot()), Ui.full(this, 8));
        box.addView(Ui.button(this, L.t("stop"), v -> s.shutdown()), Ui.full(this, 8));
    }

    private void joinSetup() {
        Button back = Ui.button(this, L.t("back"), v -> {
            joinScreen = false;
            LinkService.lastError = null;
            lastKey = "";
            refresh();
        });
        back.setBackground(null);
        back.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        box.addView(back);

        box.addView(Ui.text(this, L.t("nearby"), 16, true), Ui.full(this, 8));
        nearbyBox = new LinearLayout(this);
        nearbyBox.setOrientation(LinearLayout.VERTICAL);
        box.addView(nearbyBox);

        box.addView(Ui.button(this, L.t("use_hotspot"), v -> {
            String g = Net.gateway(this);
            if (g == null) {
                Toast.makeText(this, L.t("no_gateway"), Toast.LENGTH_LONG).show();
            } else {
                setHost(g);
            }
        }), Ui.full(this, 12));

        addrEdit = new EditText(this);
        addrEdit.setHint(L.t("addr_hint"));
        addrEdit.setSingleLine(true);
        addrEdit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        addrEdit.setText(hostText);
        addrEdit.addTextChangedListener(watcher(t -> hostText = t));
        box.addView(addrEdit, Ui.full(this, 12));

        EditText pinEdit = new EditText(this);
        pinEdit.setHint(L.t("pin_hint"));
        pinEdit.setSingleLine(true);
        pinEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        pinEdit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        pinEdit.setTextSize(22);
        pinEdit.setText(pinText);
        pinEdit.addTextChangedListener(watcher(t -> pinText = t));
        box.addView(pinEdit, Ui.full(this, 8));

        addError();
        box.addView(Ui.bigButton(this, L.t("connect"), v -> connect()), Ui.full(this, 12));
        box.addView(Ui.small(this, L.t("net_hint")), Ui.full(this, 12));

        renderNearby();
        startDiscovery();
    }

    private void setHost(String h) {
        hostText = h;
        if (addrEdit != null) addrEdit.setText(h);
    }

    private void renderNearby() {
        if (nearbyBox == null) return;
        nearbyBox.removeAllViews();
        if (discovery == null || discovery.found.isEmpty()) {
            nearbyBox.addView(Ui.small(this, L.t("searching")));
            return;
        }
        for (Map.Entry<String, String> e : discovery.found.entrySet()) {
            final String ip = e.getValue();
            nearbyBox.addView(Ui.button(this, "📱  " + e.getKey() + "   ·   " + ip, v -> setHost(ip)), Ui.full(this, 4));
        }
    }

    private void startDiscovery() {
        if (discovery == null) discovery = new Net.Discovery(this, this::renderNearby);
        discovery.start();
    }

    private void stopDiscovery() {
        if (discovery != null) discovery.stop();
    }

    private void joinPanel(LinkService s, LinkService.State st) {
        if (st != LinkService.State.CONNECTED) {
            box.addView(Ui.text(this, L.t("connecting"), 18, true), Ui.full(this, 24));
            box.addView(Ui.button(this, L.t("cancel"), v -> s.shutdown()), Ui.full(this, 16));
            return;
        }
        box.addView(Ui.text(this, L.f("connected_to", s.peerName), 18, true), Ui.full(this, 16));
        box.addView(Ui.bigButton(this, L.t("open_mirror"), v -> startActivity(new Intent(this, MirrorActivity.class))), Ui.full(this, 12));
        box.addView(Ui.button(this, L.t("float_btn"), v -> {
            if (openFloating(this)) moveTaskToBack(true);
        }), Ui.full(this, 8));
        box.addView(Ui.button(this, L.t("send_files"), v -> pickFiles()), Ui.full(this, 8));
        transferView = Ui.text(this, "", 15, false);
        box.addView(transferView, Ui.full(this, 8));
        box.addView(Ui.button(this, L.t("disconnect"), v -> s.shutdown()), Ui.full(this, 8));
    }

    // ------------------------------------------------------------------ actions

    private void startPhone() {
        LinkService.lastError = null;
        ArrayList<String> need = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.RECORD_AUDIO);
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (need.isEmpty()) askCapture();
        else requestPermissions(need.toArray(new String[0]), REQ_PERMS);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == REQ_PERMS) askCapture();
    }

    private void askCapture() {
        MediaProjectionManager mpm = getSystemService(MediaProjectionManager.class);
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE);
    }

    private void connect() {
        String h = hostText.trim();
        String p = pinText.trim();
        if (h.isEmpty()) {
            Toast.makeText(this, L.t("need_address"), Toast.LENGTH_SHORT).show();
            return;
        }
        if (!p.matches("\\d{6}")) {
            Toast.makeText(this, L.t("need_pin"), Toast.LENGTH_SHORT).show();
            return;
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 9);
        }
        prefs.edit().putString("lastHost", h).apply();
        LinkService.lastError = null;
        stopDiscovery();
        startForegroundService(new Intent(this, LinkService.class)
                .setAction(LinkService.ACTION_JOIN)
                .putExtra(LinkService.EXTRA_HOST, h)
                .putExtra(LinkService.EXTRA_PIN, p));
    }

    private void pickFiles() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(i, REQ_FILES);
        } catch (ActivityNotFoundException ignored) {
        }
    }

    private void openHotspot() {
        try {
            startActivity(new Intent(Intent.ACTION_MAIN).setClassName("com.android.settings", "com.android.settings.TetherSettings"));
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS));
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_CAPTURE) {
            if (res == RESULT_OK && data != null) {
                startForegroundService(new Intent(this, LinkService.class)
                        .setAction(LinkService.ACTION_HOST)
                        .putExtra(LinkService.EXTRA_CODE, res)
                        .putExtra(LinkService.EXTRA_DATA, data));
            } else {
                Toast.makeText(this, L.t("capture_denied"), Toast.LENGTH_SHORT).show();
            }
        } else if (req == REQ_FILES && res == RESULT_OK && data != null) {
            List<Uri> uris = urisFrom(data);
            LinkService s = LinkService.get();
            if (s != null && !uris.isEmpty()) s.sendFiles(uris, null);
        }
    }

    /** Opens the floating mirror, or sends the user to grant "Display over other apps". */
    static boolean openFloating(Activity a) {
        LinkService s = LinkService.get();
        if (s == null || s.role != LinkService.Role.JOIN) return false;
        if (!Settings.canDrawOverlays(a)) {
            Toast.makeText(a, L.t("float_perm"), Toast.LENGTH_LONG).show();
            try {
                a.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + a.getPackageName())));
            } catch (Exception ignored) {
            }
            return false;
        }
        s.openFloat();
        return true;
    }

    static List<Uri> urisFrom(Intent data) {
        ArrayList<Uri> r = new ArrayList<>();
        ClipData cd = data.getClipData();
        if (cd != null) {
            for (int i = 0; i < cd.getItemCount(); i++) {
                Uri u = cd.getItemAt(i).getUri();
                if (u != null) r.add(u);
            }
        }
        if (r.isEmpty() && data.getData() != null) r.add(data.getData());
        return r;
    }

    private interface TextCb { void on(String t); }

    private static TextWatcher watcher(TextCb cb) {
        return new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable e) { cb.on(e.toString()); }
        };
    }
}
