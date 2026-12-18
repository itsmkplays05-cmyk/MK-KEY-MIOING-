package com.mk.keymapper;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    TextView status;
    Button profBtn;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        int p = (int) (20 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(p, p, p, p);
        root.setBackgroundColor(Color.WHITE);

        TextView title = new TextView(this);
        title.setText("Key Mapper");
        title.setTextSize(28);
        title.setTextColor(Color.BLACK);
        root.addView(title);

        status = new TextView(this);
        status.setTextSize(16);
        status.setPadding(0, p / 2, 0, p / 2);
        root.addView(status);

        root.addView(btn("1. Enable service (Accessibility)", v ->
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))));
        root.addView(btn("2. Edit mapping", v -> {
            if (MapperService.instance == null) {
                Toast.makeText(this, "Enable the service first", Toast.LENGTH_LONG).show();
            } else {
                MapperService.instance.startEdit();
                moveTaskToBack(true);
            }
        }));
        profBtn = btn("", v -> {
            int n = Config.profile(this) % 3 + 1;
            Config.setProfile(this, n);
            if (MapperService.instance != null) MapperService.instance.reload();
            updProf();
        });
        root.addView(profBtn);
        root.addView(btn("Clear this profile", v -> {
            Config.clearProfile(this);
            if (MapperService.instance != null) MapperService.instance.reload();
            Toast.makeText(this, "Cleared", Toast.LENGTH_SHORT).show();
        }));

        seek(root, "Mouse sensitivity", "sens", 1f, 0.2f, 5f);
        seek(root, "Joystick radius (% of screen height)", "jr", 0.12f, 0.05f, 0.3f);
        seek(root, "Rapid-fire interval (ms)", "rapid", 60f, 20f, 300f);

        TextView help = new TextView(this);
        help.setTextSize(14);
        help.setTextColor(Color.DKGRAY);
        help.setPadding(0, p, 0, 0);
        help.setText(
            "EDIT MODE (blue = keys, pink = WASD joystick, green = camera):\n"
            + "- Press a keyboard key, then tap the screen spot. Choose Type first:\n"
            + "  TAP, HOLD, RAPID (auto-fire while held), TOGGLE (press once = hold, again = release).\n"
            + "- L-Click / R-Click / M-Click / Scroll buttons: map mouse buttons and wheel the same way.\n"
            + "- Joystick: tap the center, then WASD drags it.\n"
            + "- Camera: tap the point mouse-look starts from (used in mouse mode).\n"
            + "- Rec macro: tap/swipe/long-press the screen to record (timing is saved), "
            + "press Stop rec, then press the key or mouse button to bind. "
            + "Macro mode: ONCE, LOOP (while key held), TOGGLE (loop on/off).\n"
            + "- Delete key: then press the key to remove it.\n"
            + "- Done or Back key = finish.\n\n"
            + "PLAY KEYS:\n"
            + "F5 / F6 / F7 = profile 1 / 2 / 3\n"
            + "F8 = mapping ON/OFF\n"
            + "F9 = mouse mode ON/OFF (mouse look + clicks; experimental, needs pointer capture. "
            + "Keyboard typing in the game does not work while it is on.)\n\n"
            + "No root / ADB / activation needed. It uses Android's gesture API, so some games "
            + "may limit very fast multi-touch.");
        root.addView(help);

        ScrollView sv = new ScrollView(this);
        sv.addView(root);
        setContentView(sv);
    }

    void seek(LinearLayout root, String label, String key, float def, float min, float max) {
        TextView tv = new TextView(this);
        tv.setTextColor(Color.BLACK);
        tv.setPadding(0, 24, 0, 0);
        SeekBar sb = new SeekBar(this);
        sb.setMax(100);
        float cur = Config.getF(this, key, def);
        sb.setProgress((int) ((cur - min) / (max - min) * 100));
        tv.setText(label + ": " + fmt(cur));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int pr, boolean user) {
                float v = min + (max - min) * pr / 100f;
                Config.setF(MainActivity.this, key, v);
                tv.setText(label + ": " + fmt(v));
                if (MapperService.instance != null) MapperService.instance.reload();
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        root.addView(tv);
        root.addView(sb);
    }

    String fmt(float v) { return String.format(java.util.Locale.US, "%.2f", v); }

    Button btn(String t, android.view.View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(t);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        return b;
    }

    void updProf() { profBtn.setText("Profile: " + Config.profile(this) + " (tap to switch)"); }

    @Override protected void onResume() {
        super.onResume();
        boolean on = MapperService.instance != null;
        status.setText(on ? "Service: ON" : "Service: OFF");
        status.setTextColor(on ? Color.rgb(0, 130, 0) : Color.RED);
        updProf();
    }
}
