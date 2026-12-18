package com.mk.keymapper;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.accessibilityservice.GestureDescription.StrokeDescription;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class MapperService extends AccessibilityService {
    static MapperService instance;
    static final int NONE = -100, M_LEFT = -1, M_RIGHT = -2, M_MID = -3, M_SUP = -4, M_SDN = -5;

    Handler h = new Handler(Looper.getMainLooper());
    WindowManager wm;

    boolean enabled = true, edit = false, mouseMode = false;
    List<Config.Bind> binds = new ArrayList<>();
    float[] joy, cam;
    float sens = 1f, joyR = 0.12f;
    int rapidMs = 60;
    Set<Integer> wasd = new HashSet<>();

    // ---- gesture engine state ----
    static class Touch {
        StrokeDescription stroke;
        float sx, sy, x, y, nx, ny;
        boolean release;
    }
    Map<String, Touch> touches = new LinkedHashMap<>();
    List<float[]> shots = new ArrayList<>();
    boolean busy = false, dirty = false;

    // ---- macros / rapid ----
    static class MacroRun { Config.Bind b; int idx = 0; boolean active = true; }
    Map<Integer, MacroRun> running = new HashMap<>();
    Map<Integer, Runnable> rapids = new HashMap<>();

    // ---- mouse ----
    FrameLayout mouseView;
    boolean[] mbtn = new boolean[3];
    boolean camActive = false;
    int camN = 0;
    float camOx, camOy;
    Runnable camIdle = new Runnable() {
        @Override public void run() {
            if (camActive) { release("cam" + (camN % 2)); camActive = false; camOx = 0; camOy = 0; }
        }
    };

    // ---- edit overlay state ----
    FrameLayout overlay, markers;
    TextView info;
    Button typeBtn, mmodeBtn, recBtn;
    int pendingKey = NONE, pendType = 0, pendMacroMode = 0;
    boolean pendingJoy, pendingCam, pendingDelete, recording;
    List<Config.Step> recSteps = new ArrayList<>();
    List<Config.Step> readyMacro = null;
    long lastEnd, dT;
    float dX, dY;

    @Override protected void onServiceConnected() {
        instance = this;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        reload();
    }

    @Override public boolean onUnbind(Intent i) {
        instance = null;
        stopEdit();
        stopMouse();
        return super.onUnbind(i);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) { }
    @Override public void onInterrupt() { }

    void reload() {
        binds = Config.load(this);
        joy = Config.pt(this, "j");
        cam = Config.pt(this, "c");
        sens = Config.getF(this, "sens", 1f);
        joyR = Config.getF(this, "jr", 0.12f);
        rapidMs = (int) Config.getF(this, "rapid", 60f);
    }

    DisplayMetrics dm() {
        DisplayMetrics d = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(d);
        return d;
    }

    static float cl(float v, float max) { return Math.max(0, Math.min(max, v)); }

    // =============== keyboard ===============
    @Override protected boolean onKeyEvent(KeyEvent ev) {
        int code = ev.getKeyCode();
        boolean down = ev.getAction() == KeyEvent.ACTION_DOWN;
        boolean rep = ev.getRepeatCount() > 0;

        if (edit) {
            if (code == KeyEvent.KEYCODE_BACK) { if (down) stopEdit(); return true; }
            if (down && !rep) editKey(code);
            return true;
        }
        boolean fkey = code >= KeyEvent.KEYCODE_F5 && code <= KeyEvent.KEYCODE_F9;
        if (fkey) {
            if (down && !rep) {
                if (code == KeyEvent.KEYCODE_F8) {
                    enabled = !enabled;
                    if (!enabled) { releaseAll(); stopMouse(); }
                    toast(enabled ? "Mapping ON" : "Mapping OFF");
                } else if (code == KeyEvent.KEYCODE_F9) {
                    if (mouseMode) stopMouse(); else startMouse();
                } else {
                    int p = code - KeyEvent.KEYCODE_F5 + 1;
                    Config.setProfile(this, p);
                    releaseAll();
                    reload();
                    toast("Profile " + p);
                }
            }
            return true;
        }
        if (!enabled) return false;
        return handle(code, down, rep);
    }

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    Config.Bind find(int code) {
        for (Config.Bind b : binds) if (b.key == code) return b;
        return null;
    }

    // shared by keyboard and mouse buttons
    boolean handle(int code, boolean down, boolean repeat) {
        if (joy != null && (code == KeyEvent.KEYCODE_W || code == KeyEvent.KEYCODE_A
                || code == KeyEvent.KEYCODE_S || code == KeyEvent.KEYCODE_D)) {
            if (down) wasd.add(code); else wasd.remove(code);
            updateJoy();
            return true;
        }
        Config.Bind b = find(code);
        if (b == null) return false;
        if (repeat) return true;
        DisplayMetrics d = dm();
        float x = b.x * d.widthPixels, y = b.y * d.heightPixels;
        String id = "k" + code;
        switch (b.type) {
            case Config.TAP:
                if (down) oneShot(x, y, x, y, 40);
                break;
            case Config.HOLD:
                if (down) press(id, x, y, x, y); else release(id);
                break;
            case Config.TOGGLE:
                if (down) {
                    Touch t = touches.get(id);
                    if (t != null && !t.release) release(id); else press(id, x, y, x, y);
                }
                break;
            case Config.RAPID:
                if (down) startRapid(code, x, y); else stopRapid(code);
                break;
            case Config.MACRO:
                macroKey(b, down);
                break;
        }
        return true;
    }

    void updateJoy() {
        float dx = 0, dy = 0;
        if (wasd.contains(KeyEvent.KEYCODE_A)) dx -= 1;
        if (wasd.contains(KeyEvent.KEYCODE_D)) dx += 1;
        if (wasd.contains(KeyEvent.KEYCODE_W)) dy -= 1;
        if (wasd.contains(KeyEvent.KEYCODE_S)) dy += 1;
        if (dx == 0 && dy == 0) { release("joy"); return; }
        DisplayMetrics d = dm();
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        float r = joyR * d.heightPixels;
        float cx = joy[0] * d.widthPixels, cy = joy[1] * d.heightPixels;
        press("joy", cx, cy, cx + dx / len * r, cy + dy / len * r);
    }

    // =============== rapid fire ===============
    void startRapid(int code, float x, float y) {
        if (rapids.containsKey(code)) return;
        Runnable r = new Runnable() {
            @Override public void run() {
                oneShot(x, y, x, y, 30);
                h.postDelayed(this, Math.max(30, rapidMs));
            }
        };
        rapids.put(code, r);
        h.post(r);
    }

    void stopRapid(int code) {
        Runnable r = rapids.remove(code);
        if (r != null) h.removeCallbacks(r);
    }

    // =============== macros ===============
    void macroKey(Config.Bind b, boolean down) {
        MacroRun cur = running.get(b.key);
        if (b.mmode == 0) {
            if (down && cur == null) startMacro(b);
        } else if (b.mmode == 1) {
            if (down && cur == null) startMacro(b);
            else if (!down && cur != null) stopMacro(b.key);
        } else {
            if (down) { if (cur == null) startMacro(b); else stopMacro(b.key); }
        }
    }

    void startMacro(Config.Bind b) {
        if (b.steps.isEmpty()) return;
        MacroRun r = new MacroRun();
        r.b = b;
        running.put(b.key, r);
        macroStep(r);
    }

    void stopMacro(int key) {
        MacroRun r = running.remove(key);
        if (r != null) r.active = false;
    }

    void macroStep(MacroRun r) {
        if (!r.active) return;
        List<Config.Step> s = r.b.steps;
        if (r.idx >= s.size()) {
            if (r.b.mmode != 0) r.idx = 0;
            else { r.active = false; if (running.get(r.b.key) == r) running.remove(r.b.key); return; }
        }
        Config.Step st = s.get(r.idx++);
        DisplayMetrics d = dm();
        float w = d.widthPixels, hh = d.heightPixels;
        long delay = 1;
        switch (st.t) {
            case Config.S_WAIT: delay = Math.max(1, st.d); break;
            case Config.S_TAP:
                oneShot(st.x * w, st.y * hh, st.x * w, st.y * hh, 40);
                delay = 60; break;
            case Config.S_HOLD:
                oneShot(st.x * w, st.y * hh, st.x * w, st.y * hh, Math.max(1, st.d));
                delay = st.d + 20; break;
            case Config.S_SWIPE:
                oneShot(st.x * w, st.y * hh, st.x2 * w, st.y2 * hh, Math.max(1, st.d));
                delay = st.d + 20; break;
        }
        h.postDelayed(() -> macroStep(r), delay);
    }

    // =============== mouse mode ===============
    void startMouse() {
        if (mouseMode) return;
        if (cam == null) cam = new float[]{0.7f, 0.5f};
        mouseView = new FrameLayout(this);
        mouseView.setFocusable(true);
        mouseView.setFocusableInTouchMode(true);
        mouseView.setOnCapturedPointerListener((v, e) -> onMouse(e));
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
            1, 1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        try { wm.addView(mouseView, lp); } catch (Exception e) { toast("Mouse mode failed"); return; }
        mouseMode = true;
        h.postDelayed(() -> {
            if (mouseView != null) { mouseView.requestFocus(); mouseView.requestPointerCapture(); }
        }, 300);
        toast("Mouse mode ON (F9 to stop)");
    }

    void stopMouse() {
        if (mouseView != null) {
            try { mouseView.releasePointerCapture(); } catch (Exception e) { }
            try { wm.removeView(mouseView); } catch (Exception e) { }
            mouseView = null;
        }
        if (mouseMode) toast("Mouse mode OFF");
        mouseMode = false;
        h.removeCallbacks(camIdle);
        camIdle.run();
        for (int i = 0; i < 3; i++) mbtn[i] = false;
    }

    boolean onMouse(MotionEvent e) {
        if (!enabled) return true;
        int act = e.getActionMasked();
        if (act == MotionEvent.ACTION_SCROLL) {
            float v = e.getAxisValue(MotionEvent.AXIS_VSCROLL);
            if (v != 0) {
                int code = v > 0 ? M_SUP : M_SDN;
                handle(code, true, false);
                h.postDelayed(() -> handle(code, false, false), 60);
            }
            return true;
        }
        int bs = e.getButtonState();
        mouseBtn(0, M_LEFT, (bs & MotionEvent.BUTTON_PRIMARY) != 0);
        mouseBtn(1, M_RIGHT, (bs & MotionEvent.BUTTON_SECONDARY) != 0);
        mouseBtn(2, M_MID, (bs & MotionEvent.BUTTON_TERTIARY) != 0);
        if (act == MotionEvent.ACTION_MOVE || act == MotionEvent.ACTION_HOVER_MOVE)
            camMove(e.getX() * sens, e.getY() * sens);
        return true;
    }

    void mouseBtn(int i, int code, boolean pressed) {
        if (mbtn[i] != pressed) { mbtn[i] = pressed; handle(code, pressed, false); }
    }

    void camMove(float dx, float dy) {
        if (dx == 0 && dy == 0) return;
        DisplayMetrics d = dm();
        float cx = cam[0] * d.widthPixels, cy = cam[1] * d.heightPixels;
        float R = 0.15f * Math.min(d.widthPixels, d.heightPixels);
        if (camActive) {
            camOx += dx; camOy += dy;
            if (Math.hypot(camOx, camOy) > R) {
                release("cam" + (camN % 2));
                camActive = false;
            }
        }
        if (!camActive) {
            camN++;
            camActive = true;
            camOx = dx; camOy = dy;
        }
        press("cam" + (camN % 2), cx, cy, cx + camOx, cy + camOy);
        h.removeCallbacks(camIdle);
        h.postDelayed(camIdle, 150);
    }

    // =============== gesture engine ===============
    void oneShot(float x1, float y1, float x2, float y2, long dur) {
        shots.add(new float[]{x1, y1, x2, y2, dur});
        flush();
    }

    void press(String id, float sx, float sy, float nx, float ny) {
        Touch t = touches.get(id);
        if (t == null) { t = new Touch(); t.sx = sx; t.sy = sy; touches.put(id, t); }
        t.nx = nx; t.ny = ny; t.release = false;
        flush();
    }

    void release(String id) {
        Touch t = touches.get(id);
        if (t == null) return;
        if (t.stroke == null) touches.remove(id); else t.release = true;
        flush();
    }

    void releaseAll() {
        wasd.clear();
        for (Integer k : new ArrayList<>(rapids.keySet())) stopRapid(k);
        for (Integer k : new ArrayList<>(running.keySet())) stopMacro(k);
        for (String id : new ArrayList<>(touches.keySet())) {
            Touch t = touches.get(id);
            if (t.stroke == null) touches.remove(id); else t.release = true;
        }
        camActive = false;
        flush();
    }

    void flush() {
        if (busy) { dirty = true; return; }
        DisplayMetrics d = dm();
        float mw = d.widthPixels - 1, mh = d.heightPixels - 1;
        GestureDescription.Builder b = new GestureDescription.Builder();
        int count = 0;
        try {
            Iterator<float[]> si = shots.iterator();
            while (si.hasNext() && count < 8) {
                float[] s = si.next();
                si.remove();
                Path p = new Path();
                p.moveTo(cl(s[0], mw), cl(s[1], mh));
                if (s[0] != s[2] || s[1] != s[3]) p.lineTo(cl(s[2], mw), cl(s[3], mh));
                b.addStroke(new StrokeDescription(p, 0, Math.max(1, (long) s[4])));
                count++;
            }
            Iterator<Map.Entry<String, Touch>> it = touches.entrySet().iterator();
            while (it.hasNext() && count < 10) {
                Touch t = it.next().getValue();
                Path p = new Path();
                if (t.stroke == null) {
                    float nx = cl(t.nx, mw), ny = cl(t.ny, mh);
                    p.moveTo(cl(t.sx, mw), cl(t.sy, mh));
                    p.lineTo(nx, ny);
                    t.stroke = new StrokeDescription(p, 0, 20, true);
                    t.x = nx; t.y = ny;
                } else if (t.release) {
                    p.moveTo(t.x, t.y);
                    b.addStroke(t.stroke.continueStroke(p, 0, 1, false));
                    count++;
                    it.remove();
                    continue;
                } else {
                    float nx = cl(t.nx, mw), ny = cl(t.ny, mh);
                    p.moveTo(t.x, t.y);
                    p.lineTo(nx, ny);
                    t.stroke = t.stroke.continueStroke(p, 0, 20, true);
                    t.x = nx; t.y = ny;
                }
                b.addStroke(t.stroke);
                count++;
            }
        } catch (Exception e) {
            touches.clear(); shots.clear();
            return;
        }
        if (count == 0) return;
        busy = true;
        boolean ok;
        try {
            ok = dispatchGesture(b.build(), new GestureResultCallback() {
                @Override public void onCompleted(GestureDescription g) {
                    busy = false;
                    if (dirty) { dirty = false; flush(); }
                }
                @Override public void onCancelled(GestureDescription g) {
                    busy = false; dirty = false; touches.clear();
                    camActive = false;
                }
            }, null);
        } catch (Exception e) { ok = false; }
        if (!ok) { busy = false; touches.clear(); }
    }

    // =============== edit mode ===============
    static String keyName(int c) {
        switch (c) {
            case M_LEFT: return "L-CLICK";
            case M_RIGHT: return "R-CLICK";
            case M_MID: return "M-CLICK";
            case M_SUP: return "SCROLL-UP";
            case M_SDN: return "SCROLL-DN";
        }
        return KeyEvent.keyCodeToString(c).replace("KEYCODE_", "");
    }

    static final String[] TYPES = {"TAP", "HOLD", "RAPID", "TOGGLE"};
    static final String[] MMODES = {"ONCE", "LOOP", "TOGGLE"};

    void startEdit() {
        if (edit) return;
        stopMouse();
        releaseAll();
        edit = true;
        pendingKey = NONE; pendType = 0; pendMacroMode = 0;
        pendingJoy = pendingCam = pendingDelete = recording = false;
        readyMacro = null;

        overlay = new FrameLayout(this);
        overlay.setBackgroundColor(0x66000000);
        markers = new FrameLayout(this);
        overlay.addView(markers, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackgroundColor(0xDD000000);
        info = new TextView(this);
        info.setTextColor(Color.WHITE);
        info.setTextSize(13);
        info.setPadding(16, 8, 16, 4);
        bar.addView(info);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        typeBtn = small("Type: TAP", v -> {
            pendType = (pendType + 1) % TYPES.length;
            typeBtn.setText("Type: " + TYPES[pendType]);
        });
        row.addView(typeBtn);
        row.addView(small("Joystick", v -> { clearPend(); pendingJoy = true; setInfo(); }));
        row.addView(small("Camera", v -> { clearPend(); pendingCam = true; setInfo(); }));
        row.addView(small("L-Click", v -> editKey(M_LEFT)));
        row.addView(small("R-Click", v -> editKey(M_RIGHT)));
        row.addView(small("M-Click", v -> editKey(M_MID)));
        row.addView(small("Scroll Up", v -> editKey(M_SUP)));
        row.addView(small("Scroll Dn", v -> editKey(M_SDN)));
        recBtn = small("Rec macro", v -> toggleRec());
        row.addView(recBtn);
        mmodeBtn = small("Macro: ONCE", v -> {
            pendMacroMode = (pendMacroMode + 1) % MMODES.length;
            mmodeBtn.setText("Macro: " + MMODES[pendMacroMode]);
        });
        row.addView(mmodeBtn);
        row.addView(small("Delete key", v -> { clearPend(); pendingDelete = true; setInfo(); }));
        row.addView(small("Clear", v -> {
            Config.clearProfile(this); reload(); refreshMarkers();
        }));
        row.addView(small("Done", v -> stopEdit()));
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.addView(row);
        bar.addView(hs);
        overlay.addView(bar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        overlay.setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            if (recording) {
                if (a == MotionEvent.ACTION_DOWN) {
                    dX = e.getRawX(); dY = e.getRawY(); dT = SystemClock.uptimeMillis();
                } else if (a == MotionEvent.ACTION_UP) {
                    recordStep(e.getRawX(), e.getRawY());
                }
                return true;
            }
            if (a == MotionEvent.ACTION_UP) {
                DisplayMetrics d = dm();
                float fx = e.getRawX() / d.widthPixels, fy = e.getRawY() / d.heightPixels;
                if (pendingJoy) {
                    Config.savePt(this, "j", fx, fy); pendingJoy = false;
                } else if (pendingCam) {
                    Config.savePt(this, "c", fx, fy); pendingCam = false;
                } else if (pendingKey != NONE) {
                    removeBind(pendingKey);
                    Config.Bind nb = new Config.Bind();
                    nb.key = pendingKey; nb.x = fx; nb.y = fy; nb.type = pendType;
                    binds.add(nb);
                    Config.save(this, binds);
                    pendingKey = NONE;
                }
                reload(); refreshMarkers(); setInfo();
            }
            return true;
        });

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
            -1, -1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT);
        wm.addView(overlay, lp);
        setInfo();
        refreshMarkers();
    }

    void clearPend() {
        pendingKey = NONE; pendingJoy = pendingCam = pendingDelete = false;
    }

    Button small(String t, android.view.View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(t); b.setAllCaps(false); b.setTextSize(12);
        b.setOnClickListener(l);
        return b;
    }

    void removeBind(int key) {
        for (Iterator<Config.Bind> i = binds.iterator(); i.hasNext();)
            if (i.next().key == key) i.remove();
    }

    void editKey(int code) {
        pendingJoy = pendingCam = false;
        if (pendingDelete) {
            removeBind(code);
            Config.save(this, binds);
            pendingDelete = false;
        } else if (readyMacro != null) {
            removeBind(code);
            Config.Bind nb = new Config.Bind();
            nb.key = code; nb.type = Config.MACRO; nb.mmode = pendMacroMode;
            nb.steps = readyMacro;
            binds.add(nb);
            Config.save(this, binds);
            readyMacro = null;
        } else {
            pendingKey = code;
        }
        refreshMarkers(); setInfo();
    }

    void toggleRec() {
        if (!recording) {
            clearPend();
            recording = true;
            recSteps = new ArrayList<>();
            lastEnd = 0;
            recBtn.setText("Stop rec");
        } else {
            recording = false;
            recBtn.setText("Rec macro");
            readyMacro = recSteps.isEmpty() ? null : recSteps;
        }
        setInfo();
    }

    void recordStep(float ux, float uy) {
        long upT = SystemClock.uptimeMillis();
        long dur = upT - dT;
        DisplayMetrics d = dm();
        if (lastEnd > 0 && dT - lastEnd > 40) {
            Config.Step w = new Config.Step();
            w.t = Config.S_WAIT; w.d = (int) (dT - lastEnd);
            recSteps.add(w);
        }
        Config.Step s = new Config.Step();
        s.x = dX / d.widthPixels; s.y = dY / d.heightPixels;
        double dist = Math.hypot(ux - dX, uy - dY);
        if (dist > 40) {
            s.t = Config.S_SWIPE; s.x2 = ux / d.widthPixels; s.y2 = uy / d.heightPixels;
            s.d = (int) Math.max(dur, 100);
        } else if (dur > 250) {
            s.t = Config.S_HOLD; s.d = (int) dur;
        } else {
            s.t = Config.S_TAP;
        }
        recSteps.add(s);
        lastEnd = upT;
        setInfo();
    }

    void setInfo() {
        if (info == null) return;
        String t;
        if (recording) t = "RECORDING: tap / swipe / long-press the screen (" + recSteps.size()
            + " steps). Then press Stop rec.";
        else if (readyMacro != null) t = "Macro ready (" + readyMacro.size() + " steps, "
            + MMODES[pendMacroMode] + "). Press a keyboard key or a mouse button to bind it.";
        else if (pendingDelete) t = "Press the key / mouse button to delete.";
        else if (pendingJoy) t = "Tap where the joystick CENTER is.";
        else if (pendingCam) t = "Tap the point where mouse-look starts.";
        else if (pendingKey != NONE) t = "Key " + keyName(pendingKey) + " (" + TYPES[pendType]
            + ") - now tap the screen position.";
        else t = "Press a keyboard key (or use mouse buttons below), then tap the screen. Back key = done.";
        info.setText(t);
    }

    void refreshMarkers() {
        if (markers == null) return;
        markers.removeAllViews();
        DisplayMetrics d = dm();
        for (Config.Bind b : binds) {
            if (b.type == Config.MACRO) continue;
            String suf = b.type == Config.HOLD ? "*" : b.type == Config.RAPID ? "~"
                : b.type == Config.TOGGLE ? "^" : "";
            addMarker(keyName(b.key) + suf, b.x, b.y, 0xCC2196F3, d);
        }
        if (joy != null) addMarker("WASD", joy[0], joy[1], 0xCCE91E63, d);
        if (cam != null) addMarker("CAM", cam[0], cam[1], 0xCC2E7D32, d);
        StringBuilder sb = new StringBuilder();
        for (Config.Bind b : binds)
            if (b.type == Config.MACRO) sb.append(keyName(b.key)).append("[macro] ");
        if (sb.length() > 0) {
            TextView tv = new TextView(this);
            tv.setText(sb.toString());
            tv.setTextColor(Color.WHITE); tv.setTextSize(12);
            tv.setBackgroundColor(0xCC6A1B9A); tv.setPadding(12, 6, 12, 6);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2);
            lp.gravity = Gravity.BOTTOM | Gravity.START;
            markers.addView(tv, lp);
        }
    }

    void addMarker(String text, float fx, float fy, int color, DisplayMetrics d) {
        TextView tv = new TextView(this);
        tv.setText(text); tv.setTextColor(Color.WHITE); tv.setTextSize(12);
        tv.setBackgroundColor(color); tv.setPadding(12, 6, 12, 6);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2);
        lp.leftMargin = (int) (fx * d.widthPixels) - 30;
        lp.topMargin = (int) (fy * d.heightPixels) - 20;
        markers.addView(tv, lp);
    }

    void stopEdit() {
        edit = false; recording = false;
        if (overlay != null) {
            try { wm.removeView(overlay); } catch (Exception e) { }
            overlay = null; markers = null; info = null;
        }
        reload();
    }
}
