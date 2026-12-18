package com.itskeyn.keymapper.ui;

import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;

/** Placeholder. The 5 real screens arrive in deliverable 6. */
public class MainActivity extends AppCompatActivity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        TextView tv = new TextView(this);
        tv.setText("It's_key_n\nSkeleton OK (modules 1-2)");
        tv.setTextColor(Color.parseColor("#00E5FF"));
        tv.setTextSize(22);
        tv.setGravity(Gravity.CENTER);
        setContentView(tv);
    }
}
