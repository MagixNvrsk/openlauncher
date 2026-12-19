package com.benny.openlauncher.activity;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.benny.openlauncher.util.KidsCommsUtils;

/** Shared programmatic UI pieces for the internal call and SMS screens. */
final class KidsCommsUi {
    private KidsCommsUi() { }

    static int dp(Activity activity, int value) {
        return (int) (value * activity.getResources().getDisplayMetrics().density + 0.5f);
    }

    static GradientDrawable roundRect(int color, float radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(radius);
        return shape;
    }

    static LinearLayout createHeader(Activity activity, String title, String subtitle,
                                     View.OnClickListener backListener) {
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12),
                dp(activity, 8));
        header.setBackgroundColor(0xffe4edff);

        LinearLayout top = new LinearLayout(activity);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        Button back = new Button(activity);
        back.setText("Назад");
        back.setTextSize(15);
        back.setContentDescription("Вернуться на главный экран KidsHome");
        back.setOnClickListener(backListener);
        top.addView(back, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(activity, 52)));

        TextView titleView = new TextView(activity);
        titleView.setText(title);
        titleView.setTextColor(0xff263653);
        titleView.setTextSize(22);
        titleView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        titleView.setPadding(dp(activity, 12), 0, 0, 0);
        top.addView(titleView, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        header.addView(top);

        if (subtitle != null && subtitle.length() > 0) {
            TextView subtitleView = new TextView(activity);
            subtitleView.setText(subtitle);
            subtitleView.setTextColor(0xff4b5870);
            subtitleView.setTextSize(14);
            subtitleView.setPadding(dp(activity, 4), dp(activity, 6),
                    dp(activity, 4), 0);
            header.addView(subtitleView);
        }
        return header;
    }

    static TextView createInfoText(Activity activity, String message) {
        TextView info = new TextView(activity);
        info.setText(message);
        info.setTextColor(0xff35445f);
        info.setTextSize(16);
        info.setPadding(dp(activity, 12), dp(activity, 12), dp(activity, 12),
                dp(activity, 12));
        info.setBackground(roundRect(0xffffffff, dp(activity, 14)));
        return info;
    }

    static View createContactRow(Activity activity, String displayName, String phoneNumber,
                                 Bitmap photo, View.OnClickListener clickListener) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(activity, 76));
        row.setPadding(dp(activity, 10), dp(activity, 8), dp(activity, 10),
                dp(activity, 8));
        row.setBackground(roundRect(0xffffffff, dp(activity, 16)));
        row.setClickable(true);
        row.setFocusable(true);
        row.setContentDescription("Позвонить или написать: " + displayName);
        row.setOnClickListener(clickListener);

        if (photo != null) {
            ImageView image = new ImageView(activity);
            image.setImageBitmap(photo);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setBackground(roundRect(0xffd9e6ff, dp(activity, 28)));
            row.addView(image, new LinearLayout.LayoutParams(
                    dp(activity, 56), dp(activity, 56)));
        } else {
            TextView avatar = new TextView(activity);
            avatar.setText(KidsCommsUtils.initialOf(displayName, phoneNumber));
            avatar.setTextColor(Color.WHITE);
            avatar.setTextSize(22);
            avatar.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            avatar.setGravity(Gravity.CENTER);
            avatar.setBackground(roundRect(0xff5b7eca, dp(activity, 28)));
            row.addView(avatar, new LinearLayout.LayoutParams(
                    dp(activity, 56), dp(activity, 56)));
        }

        LinearLayout labels = new LinearLayout(activity);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(dp(activity, 12), 0, dp(activity, 6), 0);

        TextView name = new TextView(activity);
        name.setText(displayName == null || displayName.length() == 0
                ? phoneNumber : displayName);
        name.setTextColor(0xff263653);
        name.setTextSize(18);
        name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        name.setMaxLines(2);
        labels.addView(name);

        TextView number = new TextView(activity);
        number.setText(phoneNumber);
        number.setTextColor(0xff4b5870);
        number.setTextSize(14);
        number.setMaxLines(1);
        labels.addView(number);
        row.addView(labels, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        TextView arrow = new TextView(activity);
        arrow.setText(">");
        arrow.setTextColor(0xff5b7eca);
        arrow.setTextSize(22);
        row.addView(arrow);
        return row;
    }

    static void showMessage(Activity activity, String title, String message) {
        new AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("Понятно", null)
                .show();
    }
}
