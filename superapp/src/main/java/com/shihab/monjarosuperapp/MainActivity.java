package com.shihab.monjarosuperapp;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.shilapi.xcertplay.DiPlayActivity;

/** Monjaro Drive: the English feature surface for the embedded DiPlay engine. */
public final class MainActivity extends Activity {
    private static final int BG = Color.rgb(8, 13, 21);
    private static final int SURFACE = Color.rgb(18, 28, 42);
    private static final int SURFACE_ALT = Color.rgb(24, 37, 54);
    private static final int BORDER = Color.rgb(47, 68, 94);
    private static final int TEXT = Color.rgb(245, 248, 252);
    private static final int MUTED = Color.rgb(169, 184, 202);
    private static final int BLUE = Color.rgb(111, 169, 255);
    private static final int GREEN = Color.rgb(52, 211, 153);
    private static final int AMBER = Color.rgb(255, 183, 92);
    private LinearLayout root;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(Color.BLACK);
        render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (root != null) render();
    }

    private void render() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        root = column();
        root.setPadding(dp(36), dp(28), dp(36), dp(44));
        scroll.addView(root);

        root.addView(header());
        LinearLayout.LayoutParams profileParams = new LinearLayout.LayoutParams(-1, dp(64));
        profileParams.topMargin = dp(22);
        root.addView(profileBar(), profileParams);
        root.addView(sectionTitle("Daily driving"), fillTop(30));
        addPair(
                feature("▶", "CarPlay", "Wireless and USB CarPlay with automatic phone wake.",
                        "ENGINE EMBEDDED", GREEN, "Open CarPlay", v -> openDiPlay("home")),
                feature("☎", "Calls + media", "DiPlay call audio and ECARX media integration need car testing.",
                        "CAR TEST NEEDED", AMBER, "Open settings", v -> openDiPlay("settings")));

        root.addView(sectionTitle("Monjaro integrations"), fillTop(30));
        addPair(
                feature("⌁", "Wi‑Fi + startup", "Car hotspot, saved network, Bluetooth wake and auto-connect.",
                        "TESTING", AMBER, "Connection settings", v -> openDiPlay("settings")),
                feature("◆", "HUD guidance", "Direct turn and lane display needs a parked windshield check.",
                        "CAR TEST NEEDED", AMBER,
                        "Open diagnostics", v -> openDiPlay("settings")));
        addPair(
                feature("↕", "Wheel + Siri", "Next, previous, play/pause, voice and call keys for ECARX input.",
                        "TESTING", AMBER, "Wheel settings", v -> openDiPlay("settings")),
                feature("▣", "Passenger display", "Launch the optional passenger-screen suite when it is installed.",
                        packageInstalled("com.simplemobiletools.applauncher") ? "INSTALLED" : "OPTIONAL",
                        packageInstalled("com.simplemobiletools.applauncher") ? GREEN : MUTED,
                        "Open passenger", v -> openOptional("com.simplemobiletools.applauncher", "Passenger launcher")));

        root.addView(sectionTitle("Starter Pack compatibility"), fillTop(30));
        addPair(
                feature("◈", "Dashboard themes", "English control surface reserved for supported dashboard providers.",
                        packageInstalled("com.auto_soft.monjaro_dashboard") ? "PROVIDER FOUND" : "OEM PROVIDER REQUIRED",
                        packageInstalled("com.auto_soft.monjaro_dashboard") ? GREEN : AMBER,
                        "Check provider", v -> capabilityToast("Dashboard themes")),
                feature("☼", "Comfort + climate", "Seat, HVAC and drive-mode controls require an authorized ECARX capability.",
                        "OEM PERMISSION REQUIRED", AMBER, "Check capability", v -> capabilityToast("Comfort controls")));
        addPair(
                feature("▤", "Diagnostics", "Save reports for calls, media, Bluetooth and HUD troubleshooting.",
                        "LOCAL ONLY", BLUE, "Open diagnostics", v -> openDiPlay("settings")),
                feature("!", "Safety boundary", "No firmware, CAN, ELKA, seat, HVAC or drive-mode writes are performed silently.",
                        "PROTECTED", GREEN, "Read status", v -> capabilityToast("Vehicle controls")));

        root.addView(text("Monjaro Drive  ·  English interface  ·  DiPlay engine 0.2.24", 13, MUTED), fillTop(28));
        setContentView(scroll);
    }

    private View header() {
        LinearLayout box = row();
        box.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.geely_logo);
        logo.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        box.addView(logo, new LinearLayout.LayoutParams(dp(154), dp(86)));
        LinearLayout titles = column();
        titles.setPadding(dp(20), 0, 0, 0);
        titles.addView(text("Monjaro Drive", 32, TEXT, true), fillWrap());
        titles.addView(text("CarPlay, calls, media, HUD and vehicle tools", 16, MUTED), fillTop(6));
        box.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));
        box.addView(chip(isKx11() ? "KX11 PROFILE" : "EMULATOR", isKx11() ? GREEN : BLUE));
        return box;
    }

    private View profileBar() {
        LinearLayout bar = row();
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(18), dp(14), dp(18), dp(14));
        bar.setBackground(round(SURFACE, BORDER, 18));
        addDot(bar, GREEN);
        bar.addView(text("DiPlay engine embedded", 14, TEXT, true), new LinearLayout.LayoutParams(0, -2, 1f));
        addDot(bar, packageInstalled("ecarx.xsf.mediacenter") ? GREEN : AMBER);
        bar.addView(text(packageInstalled("ecarx.xsf.mediacenter") ? "ECARX media center detected" : "ECARX media center not detected", 14, MUTED), fillWrap());
        return bar;
    }

    private View feature(String icon, String title, String body, String status, int statusColor,
                         String action, View.OnClickListener listener) {
        LinearLayout card = column();
        card.setPadding(dp(20), dp(18), dp(20), dp(18));
        card.setBackground(round(SURFACE, BORDER, 20));
        LinearLayout heading = row();
        heading.setGravity(Gravity.CENTER_VERTICAL);
        TextView glyph = text(icon, 21, BLUE, true);
        glyph.setGravity(Gravity.CENTER);
        glyph.setBackground(round(SURFACE_ALT, BORDER, 18));
        heading.addView(glyph, new LinearLayout.LayoutParams(dp(44), dp(44)));
        TextView titleView = text(title, 20, TEXT, true);
        titleView.setPadding(dp(14), 0, 0, 0);
        heading.addView(titleView, new LinearLayout.LayoutParams(0, -2, 1f));
        heading.addView(chip(status, statusColor));
        card.addView(heading);
        card.addView(text(body, 14, MUTED), fillTop(14));
        TextView actionView = text(action, 15, TEXT, true);
        actionView.setGravity(Gravity.CENTER);
        actionView.setMinHeight(dp(48));
        actionView.setBackground(round(SURFACE_ALT, BORDER, 14));
        actionView.setOnClickListener(listener);
        card.addView(actionView, fillTop(18));
        return card;
    }

    private void addPair(View first, View second) {
        LinearLayout pair = row();
        pair.setGravity(Gravity.TOP);
        pair.addView(first, new LinearLayout.LayoutParams(0, -2, 1f));
        pair.addView(new View(this), new LinearLayout.LayoutParams(dp(18), 1));
        pair.addView(second, new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(pair, fillTop(16));
    }

    private TextView sectionTitle(String value) {
        TextView view = text(value.toUpperCase(), 13, BLUE, true);
        view.setLetterSpacing(.12f);
        return view;
    }

    private TextView chip(String value, int color) {
        TextView view = text(value, 11, color, true);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(10), dp(6), dp(10), dp(6));
        view.setBackground(round(Color.argb(45, Color.red(color), Color.green(color), Color.blue(color)), color, 14));
        return view;
    }

    private void addDot(LinearLayout parent, int color) {
        TextView dot = text("●", 13, color, true);
        dot.setPadding(0, 0, dp(8), 0);
        parent.addView(dot, new LinearLayout.LayoutParams(-2, -2));
    }

    private void openDiPlay(String page) {
        try {
            startActivity(new Intent(this, DiPlayActivity.class).putExtra("page", page));
        } catch (ActivityNotFoundException error) {
            Toast.makeText(this, "Embedded DiPlay engine could not start", Toast.LENGTH_LONG).show();
        }
    }

    private void openOverlaySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (ActivityNotFoundException error) {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
        }
    }

    private void openOptional(String packageName, String label) {
        Intent intent = getPackageManager().getLaunchIntentForPackage(packageName);
        if (intent == null) {
            Toast.makeText(this, label + " is not installed", Toast.LENGTH_LONG).show();
            return;
        }
        startActivity(intent);
    }

    private void capabilityToast(String feature) {
        Toast.makeText(this, feature + ": OEM capability must be verified on the KX11 firmware", Toast.LENGTH_LONG).show();
    }

    private boolean packageInstalled(String packageName) {
        try {
            getPackageManager().getApplicationInfo(packageName, 0);
            return true;
        } catch (PackageManager.NameNotFoundException ignored) {
            return false;
        }
    }

    private boolean isKx11() {
        String value = (Build.MODEL + " " + Build.DEVICE + " " + Build.PRODUCT).toLowerCase();
        return value.contains("kx11") || value.contains("monjaro") || value.contains("kx11_high");
    }

    private LinearLayout column() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private LinearLayout row() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.HORIZONTAL);
        return view;
    }

    private TextView text(String value, int size, int color) {
        return text(value, size, color, false);
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        view.setLineSpacing(dp(2), 1f);
        return view;
    }

    private LinearLayout.LayoutParams fillWrap() {
        return new LinearLayout.LayoutParams(-1, -2);
    }

    private LinearLayout.LayoutParams fillTop(int top) {
        LinearLayout.LayoutParams params = fillWrap();
        params.topMargin = dp(top);
        return params;
    }

    private GradientDrawable round(int fill, int stroke, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(radiusDp));
        drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
