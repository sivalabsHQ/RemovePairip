package com.sivalabs.rmpairip;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.TextView;

/**
 * SivaLabs RM PairIP - skeleton screen.
 *
 * Next steps (to be added gradually):
 *  - pick an APK and detect PairIP (com/pairip classes, libpairipcore.so, PairIP assets)
 *  - list native libs with their DT_NEEDED deps
 *  - replace libs from a donor APK and save a new APK
 */
public class MainActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        TextView tv = new TextView(this);
        tv.setText(getString(R.string.app_name) + "\nv0.1.0 - skeleton\n\nPairIP detect + lib patch coming soon");
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(18f);
        tv.setPadding(48, 48, 48, 48);
        setContentView(tv);
    }
}
