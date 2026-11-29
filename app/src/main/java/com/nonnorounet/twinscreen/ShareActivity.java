package com.nonnorounet.twinscreen;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcelable;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;

/** "Share → Twinscreen" from any app: sends the files to the connected device, then closes. */
public class ShareActivity extends Activity implements LinkService.Listener {

    private TextView status;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        L.load(this);
        LinkService s = LinkService.get();
        if (s == null || s.state != LinkService.State.CONNECTED) {
            Toast.makeText(this, L.t("not_connected"), Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        ArrayList<Uri> uris = collect(getIntent());
        if (uris.isEmpty()) {
            finish();
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.addView(Ui.text(this, "Twinscreen", 24, true));
        box.addView(Ui.text(this, L.t("sending_title"), 17, false));
        status = Ui.small(this, "");
        box.addView(status);
        Ui.fitInsets(box, Ui.dp(this, 24));
        setContentView(box);
        LinkService.addListener(this);
        s.sendFiles(uris, this::finish);
    }

    @Override
    protected void onDestroy() {
        LinkService.removeListener(this);
        super.onDestroy();
    }

    @Override
    public void onLinkChanged() {
        LinkService s = LinkService.get();
        if (status != null && s != null) status.setText(s.transfer);
    }

    @SuppressWarnings("deprecation")
    private static ArrayList<Uri> collect(Intent i) {
        ArrayList<Uri> r = new ArrayList<>();
        if (i == null) return r;
        if (Intent.ACTION_SEND_MULTIPLE.equals(i.getAction())) {
            ArrayList<Parcelable> list = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (list != null) for (Parcelable p : list) if (p instanceof Uri) r.add((Uri) p);
        } else {
            Parcelable p = i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (p instanceof Uri) r.add((Uri) p);
        }
        if (r.isEmpty()) {
            ClipData cd = i.getClipData();
            if (cd != null) {
                for (int k = 0; k < cd.getItemCount(); k++) {
                    Uri u = cd.getItemAt(k).getUri();
                    if (u != null) r.add(u);
                }
            }
        }
        return r;
    }
}
