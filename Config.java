package com.mk.keymapper;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

public class Config {
    static final int TAP = 0, HOLD = 1, RAPID = 2, TOGGLE = 3, MACRO = 4;
    static final int S_TAP = 0, S_HOLD = 1, S_SWIPE = 2, S_WAIT = 3;

    static class Step { int t; float x, y, x2, y2; int d; }

    static class Bind {
        int key; float x, y; int type; int mmode;
        List<Step> steps = new ArrayList<>();
    }

    static SharedPreferences sp(Context c) { return c.getSharedPreferences("km", 0); }
    static int profile(Context c) { return sp(c).getInt("profile", 1); }
    static void setProfile(Context c, int p) { sp(c).edit().putInt("profile", p).apply(); }
    static String k(Context c, String n) { return n + profile(c); }

    static float getF(Context c, String n, float def) { return sp(c).getFloat(n, def); }
    static void setF(Context c, String n, float v) { sp(c).edit().putFloat(n, v).apply(); }

    static List<Bind> load(Context c) {
        List<Bind> l = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(sp(c).getString(k(c, "b"), "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Bind b = new Bind();
                b.key = o.getInt("k");
                b.x = (float) o.optDouble("x", 0);
                b.y = (float) o.optDouble("y", 0);
                b.type = o.optInt("t", 0);
                b.mmode = o.optInt("mm", 0);
                JSONArray sa = o.optJSONArray("s");
                if (sa != null) for (int j = 0; j < sa.length(); j++) {
                    JSONObject so = sa.getJSONObject(j);
                    Step s = new Step();
                    s.t = so.getInt("t");
                    s.x = (float) so.optDouble("x", 0); s.y = (float) so.optDouble("y", 0);
                    s.x2 = (float) so.optDouble("a", 0); s.y2 = (float) so.optDouble("b", 0);
                    s.d = so.optInt("d", 0);
                    b.steps.add(s);
                }
                l.add(b);
            }
        } catch (Exception e) { }
        return l;
    }

    static void save(Context c, List<Bind> l) {
        JSONArray a = new JSONArray();
        try {
            for (Bind b : l) {
                JSONObject o = new JSONObject();
                o.put("k", b.key); o.put("x", b.x); o.put("y", b.y);
                o.put("t", b.type); o.put("mm", b.mmode);
                JSONArray sa = new JSONArray();
                for (Step s : b.steps) {
                    JSONObject so = new JSONObject();
                    so.put("t", s.t); so.put("x", s.x); so.put("y", s.y);
                    so.put("a", s.x2); so.put("b", s.y2); so.put("d", s.d);
                    sa.put(so);
                }
                o.put("s", sa);
                a.put(o);
            }
        } catch (Exception e) { }
        sp(c).edit().putString(k(c, "b"), a.toString()).apply();
    }

    static float[] pt(Context c, String n) {
        SharedPreferences s = sp(c);
        if (!s.contains(k(c, n + "x"))) return null;
        return new float[]{s.getFloat(k(c, n + "x"), 0), s.getFloat(k(c, n + "y"), 0)};
    }

    static void savePt(Context c, String n, float x, float y) {
        sp(c).edit().putFloat(k(c, n + "x"), x).putFloat(k(c, n + "y"), y).apply();
    }

    static void clearProfile(Context c) {
        sp(c).edit().remove(k(c, "b")).remove(k(c, "jx")).remove(k(c, "jy"))
            .remove(k(c, "cx")).remove(k(c, "cy")).apply();
    }
}
