package com.attc.opencode;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Full-screen Control Center settings page (opened from Settings).
 */
public final class ControlCenterActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0B0F14);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setPadding(dp(14), dp(16), dp(14), dp(8));

        TextView back = new TextView(this);
        back.setText("\u2039  Control Center");
        back.setTextColor(0xFFE6EDF3);
        back.setTypeface(Typeface.DEFAULT_BOLD);
        back.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        back.setPadding(0, dp(4), 0, dp(4));
        back.setOnClickListener(v -> finish());
        header.addView(back);
        root.addView(header);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(ControlCenter.build(this));
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
