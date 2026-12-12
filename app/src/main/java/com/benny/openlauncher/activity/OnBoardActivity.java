package com.benny.openlauncher.activity;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.benny.openlauncher.R;

/** Lightweight onboarding using platform views instead of the discontinued intro library. */
public class OnBoardActivity extends Activity {
    private int page;
    private LinearLayout root;
    private TextView title;
    private TextView description;
    private ImageView image;
    private Button next;

    private final int[] images = {0, R.drawable.intro_2, R.drawable.intro_3, R.drawable.intro_4};
    private final int[] titles = {R.string.app_name, R.string.minibar,
            R.string.pref_title__app_drawer, R.string.pref_title__search_bar};
    private final int[] descriptions = {R.string.intro1_text, R.string.intro2_text,
            R.string.intro3_text, R.string.intro4_text};
    private final int[] backgrounds = {R.color.materialBlue, R.color.materialRed,
            R.color.materialGreen, R.color.materialBlue};

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!getSharedPreferences("quickSettings", Context.MODE_PRIVATE).getBoolean("firstStart", true)) {
            getSharedPreferences("app", Context.MODE_PRIVATE)
                    .edit().putBoolean(getString(R.string.pref_key__show_intro), false).apply();
        }
        if (!getSharedPreferences("app", Context.MODE_PRIVATE)
                .getBoolean(getString(R.string.pref_key__show_intro), false)) {
            finishOnboarding();
            return;
        }

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(dp(24), dp(24), dp(24), dp(24));
        image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        root.addView(image, new LinearLayout.LayoutParams(-1, 0, 3));
        title = new TextView(this);
        title.setTextColor(Color.WHITE);
        title.setTextSize(26);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(12), 0, dp(8));
        root.addView(title, new LinearLayout.LayoutParams(-1, -2));
        description = new TextView(this);
        description.setTextColor(Color.WHITE);
        description.setTextSize(17);
        description.setGravity(Gravity.CENTER);
        root.addView(description, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.CENTER);
        Button skip = new Button(this);
        skip.setText(android.R.string.cancel);
        skip.setOnClickListener(v -> finishOnboarding());
        next = new Button(this);
        next.setText(android.R.string.next);
        next.setOnClickListener(v -> {
            if (page == images.length - 1) finishOnboarding();
            else { page++; renderPage(); }
        });
        actions.addView(skip);
        actions.addView(next);
        root.addView(actions);
        setContentView(root);
        renderPage();
    }

    private void renderPage() {
        root.setBackgroundColor(getResources().getColor(backgrounds[page]));
        image.setImageResource(images[page] == 0 ? R.mipmap.ic_launcher : images[page]);
        title.setText(titles[page]);
        description.setText(descriptions[page]);
        next.setText(page == images.length - 1 ? android.R.string.ok : android.R.string.next);
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    public void onBackPressed() {
        if (page > 0) { page--; renderPage(); }
        else finishOnboarding();
    }

    private void finishOnboarding() {
        getSharedPreferences("app", Context.MODE_PRIVATE).edit()
                .putBoolean(getString(R.string.pref_key__show_intro), false).apply();
        Intent intent = new Intent(this, HomeActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION);
        startActivity(intent);
        finish();
    }
}
