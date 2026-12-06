package dev.lsiwo.motionfg;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.util.Log;
import android.widget.Toast;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.CompoundButton;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

final class Ui {
    static int DARK = 0xff080e18;
    static int CARD = 0xe91a2a3b;
    static int CONTROL = 0xd0263d51;
    static int INK = 0xfff4f8ff;
    static int SOFT = 0xffafc0d3;
    static int LIME = 0xff8af0ca;
    static final int ACCENT_INK = 0xff10231e;
    static int BORDER = 0x88618c91;

    /** Apply the same persisted appearance mode to the in-game accessibility panel. */
    static void applyTheme(Context context) {
        boolean light = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .getInt("theme_mode", 0) == 1;
        if (light) {
            DARK = 0xffedf3f0;
            CARD = 0xeafcffff;
            CONTROL = 0xffe5eeea;
            INK = 0xff17231f;
            SOFT = 0xff52645d;
            LIME = 0xff087d66;
            BORDER = 0x66879c93;
        } else {
            DARK = 0xff080e18;
            CARD = 0xe91a2a3b;
            CONTROL = 0xd0263d51;
            INK = 0xfff4f8ff;
            SOFT = 0xffafc0d3;
            LIME = 0xff8af0ca;
            BORDER = 0x88618c91;
        }
    }
    static String[] factorLabels() {
        return new String[] { AppText.get(R.string.off), "×2", "×3", "×4", "×5", "×6" };
    }
    static final int[] FACTOR_VALUES = { 1, 2, 3, 4, 5, 6 };
    static String[] profileLabels() {
        return new String[] { AppText.get(R.string.quality), AppText.get(R.string.spatial_balanced), AppText.get(R.string.performance) };
    }
    static String[] sdrWhiteLabels() {
        return new String[] { AppText.get(R.string.label_120_nits), AppText.get(R.string.label_160_nits), AppText.get(R.string.label_203_nits), AppText.get(R.string.label_250_nits) };
    }
    static final int[] SDR_WHITE_VALUES = { 120, 160, 203, 250 };
    static String[] captureRateLabels() {
        return new String[] { AppText.get(R.string.auto), "24 FPS", "30 FPS", "45 FPS", "60 FPS", "90 FPS", "120 FPS" };
    }
    static final int[] INPUT_RATES = { 0, 24, 30, 45, 60, 90, 120 };
    static String[] outputRateLabels() {
        // Derive the labels from the shared value table so the overlay, the Compose
        // screen and the persisted setting can never drift out of sync.
        String[] labels = new String[OUTPUT_RATES.length];
        for (int i = 0; i < OUTPUT_RATES.length; i++) labels[i] = OUTPUT_RATES[i] + " FPS";
        return labels;
    }
    /** Preset adaptive targets; any integer 15-240 is also accepted from settings. */
    static final int[] OUTPUT_RATES = { 15, 24, 30, 45, 48, 60, 72, 90, 120, 144, 165, 180, 200, 240 };
    static final int GAME = 0, VIDEO = 1;

    private Ui() {}

    static int dp(Context context, int size) {
        return Math.round(size * context.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable bg(Context context, int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(context, radius));
        return shape;
    }

    static GradientDrawable surface(Context c, int color, int outline, int radius) {
        GradientDrawable shape = bg(c, color, radius);
        shape.setStroke(dp(c, 1), outline);
        return shape;
    }

    static TextView text(Context context, String label, float sp, int color, boolean bold) {
        TextView view = new TextView(context);
        view.setText(label);
        view.setTextSize(sp);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        view.setLineSpacing(dp(context, 2), 1f);
        if (bold) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }

    static TextView heading(Context c, String label) {
        TextView title = text(c, label, 19, INK, true);
        title.setAccessibilityHeading(true);
        return title;
    }

    static TextView note(Context c, String label) { return text(c, label, 13, SOFT, false); }

    static TextView button(Context context, String label, boolean primary, Runnable action) {
        TextView view = text(context, label, 15, INK, true);
        int pad = dp(context, 14);
        view.setPadding(pad, dp(context, 8), pad, dp(context, 8));
        view.setGravity(Gravity.CENTER);
        view.setMinHeight(dp(context, 48));
        buttonStyle(view, primary);
        click(view, action);
        return view;
    }

    private static void click(View view, Runnable action) {
        view.setOnClickListener(v -> {
            try {
                action.run();
            } catch (RuntimeException error) {
                Log.e("MotionFG", "UI action failed", error);
                Toast.makeText(view.getContext(), R.string.setting_could_not_be_applied, Toast.LENGTH_SHORT).show();
            }
        });
        view.setFocusable(true);
        view.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host,
                    android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(android.widget.Button.class.getName());
                info.setSelected(host.isSelected());
            }
        });
    }

    private static void buttonStyle(TextView view, boolean selected) {
        view.setTextColor(selected ? ACCENT_INK : INK);
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x298ff4d4),
                bg(view.getContext(), selected ? LIME : CONTROL, 12), null));
    }

    private static RippleDrawable touch(Context c) {
        return new RippleDrawable(ColorStateList.valueOf(0x2372e6c7), null, bg(c, -1, 8));
    }

    static LinearLayout page(Activity activity, int tab) {
        activity.getWindow().setDecorFitsSystemWindows(false);
        LinearLayout root = vertical(activity);
        GradientDrawable pageBackdrop = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[] { DARK, CARD, DARK });
        root.setBackground(pageBackdrop);
        FrameLayout box = new FrameLayout(activity);
        LinearLayout full = vertical(activity);
        FrameLayout.LayoutParams width = new FrameLayout.LayoutParams(dp(activity, 620), -1, Gravity.CENTER_HORIZONTAL);
        box.addView(full, width);
        root.addView(box, new LinearLayout.LayoutParams(-1, -1));
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            root.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return insets;
        });
        box.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int want = Math.min(r - l, dp(activity, 620));
            if (want > 0 && full.getLayoutParams().width != want) {
                width.width = want;
                full.setLayoutParams(width);
            }
        });
        int available = activity.getResources().getDisplayMetrics().widthPixels;
        width.width = Math.min(available, dp(activity, 620));

        LinearLayout top = new LinearLayout(activity);
        top.setGravity(Gravity.CENTER_VERTICAL);
        int pad = dp(activity, 21);
        top.setPadding(pad, dp(activity, 13), pad, dp(activity, 15));
        android.widget.ImageView brand = new android.widget.ImageView(activity);
        brand.setImageResource(R.drawable.ic_motion);
        brand.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        top.addView(brand, new LinearLayout.LayoutParams(dp(activity, 33), dp(activity, 33)));
        LinearLayout identity = vertical(activity);
        TextView name = text(activity, "Motion FG", 23, INK, true);
        TextView tagline = text(activity, AppText.get(R.string.real_time_frame_engine), 9, SOFT, true);
        tagline.setLetterSpacing(0.09f);
        LinearLayout.LayoutParams wordmark = new LinearLayout.LayoutParams(0, -2, 1);
        wordmark.leftMargin = dp(activity, 10);
        identity.addView(name);
        LinearLayout.LayoutParams taglineParams = new LinearLayout.LayoutParams(-2, -2);
        taglineParams.topMargin = dp(activity, 3);
        identity.addView(tagline, taglineParams);
        top.addView(identity, wordmark);
        full.addView(top, new LinearLayout.LayoutParams(-1, -2));

        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(false);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = vertical(activity);
        body.setPadding(pad, dp(activity, 4), pad, dp(activity, 16));
        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
        full.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        divider(full, 0);
        full.addView(nav(activity, tab), new LinearLayout.LayoutParams(-1, -2));
        activity.setContentView(root);
        return body;
    }

    private static LinearLayout nav(Activity c, int tab) {
        LinearLayout row = new LinearLayout(c);
        row.setBackgroundColor(DARK);
        row.setPadding(dp(c, 14), dp(c, 4), dp(c, 14), dp(c, 5));
        String[] labels = { AppText.get(R.string.game), AppText.get(R.string.video) };
        Class<?>[] activities = { MainActivity.class, VideoActivity.class };
        for (int i = 0; i < labels.length; i++) {
            int index = i;
            boolean selected = index == tab;
            LinearLayout item = vertical(c);
            item.setGravity(Gravity.CENTER);
            item.setMinimumHeight(dp(c, 54));
            item.setSelected(selected);
            item.setContentDescription(labels[i]);
            item.setBackground(selected ? surface(c, 0xff1b3439, 0xff335454, 16) : touch(c));
            Icon icon = new Icon(c, i, selected ? LIME : SOFT);
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            item.addView(icon, new LinearLayout.LayoutParams(dp(c, 23), dp(c, 23)));
            TextView title = text(c, labels[i], 12, selected ? LIME : SOFT, true);
            title.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams caption = new LinearLayout.LayoutParams(-2, -2);
            caption.topMargin = dp(c, 4);
            item.addView(title, caption);
            click(item, () -> {
                if (selected) return;
                if (CaptureService.running && index != GAME) {
                    c.stopService(new Intent(c, CaptureService.class));
                }
                c.startActivity(new Intent(c, activities[index]).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
            });
            LinearLayout.LayoutParams area = new LinearLayout.LayoutParams(0, -2, 1f);
            area.setMargins(dp(c, 3), 0, dp(c, 3), 0);
            row.addView(item, area);
        }
        return row;
    }

    static LinearLayout card(Context c) { return card(c, false); }
    static LinearLayout hero(Context c) { return card(c, true); }

    private static LinearLayout card(Context c, boolean highlight) {
        LinearLayout panel = vertical(c);
        GradientDrawable backdrop = highlight
                ? new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                        new int[] { CONTROL, CARD, DARK })
                : new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                        new int[] { CARD, CONTROL, CARD });
        backdrop.setCornerRadius(dp(c, 23));
        backdrop.setStroke(dp(c, 1), BORDER);
        panel.setBackground(backdrop);
        panel.setElevation(dp(c, highlight ? 3 : 1));
        int pad = dp(c, 17);
        panel.setPadding(pad, pad, pad, pad);
        return panel;
    }

    static LinearLayout vertical(Context c) {
        LinearLayout panel = new LinearLayout(c);
        panel.setOrientation(LinearLayout.VERTICAL);
        return panel;
    }

    static void add(LinearLayout container, View child, int space) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(container.getContext(), space);
        container.addView(child, params);
    }

    static void divider(LinearLayout container, int top) {
        View line = new View(container.getContext());
        line.setBackgroundColor(BORDER);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(container.getContext(), 1));
        p.topMargin = dp(container.getContext(), top);
        container.addView(line, p);
    }

    interface Choose { void selected(int value); }
    interface Toggle { void selected(boolean on); }

    static LinearLayout pipeline(Context c, String[] labels) {
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < labels.length; i++) {
            TextView chip = text(c, labels[i], 9, i == 1 ? LIME : SOFT, true);
            chip.setGravity(Gravity.CENTER);
            chip.setSingleLine(true);
            chip.setEllipsize(android.text.TextUtils.TruncateAt.END);
            chip.setLetterSpacing(0.045f);
            chip.setPadding(dp(c, 7), dp(c, 8), dp(c, 7), dp(c, 8));
            chip.setBackground(surface(c, i == 1 ? 0xff1a3437 : 0xff192333,
                    i == 1 ? 0xff3d6660 : BORDER, 11));
            chip.setContentDescription(labels[i]);
            LinearLayout.LayoutParams item = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i > 0) item.leftMargin = dp(c, 6);
            row.addView(chip, item);
        }
        return row;
    }

    static LinearLayout profiles(Context c, CaptureProfile initial, Choose choice) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        String[] names = profileLabels();
        int[] ids = { CaptureProfile.NATIVE_ID, CaptureProfile.BALANCED_ID, CaptureProfile.PERFORMANCE_ID };
        int[] hints = { R.string.profile_native_hint, R.string.profile_balanced_hint, R.string.profile_performance_hint };
        LinearLayout[] tiles = new LinearLayout[names.length];
        for (int index = 0; index < names.length; index++) {
            final int selectedId = ids[index];
            LinearLayout tile = vertical(c);
            tiles[index] = tile;
            tile.setGravity(Gravity.CENTER_VERTICAL);
            tile.setPadding(dp(c, 11), dp(c, 10), dp(c, 9), dp(c, 10));
            tile.setMinimumHeight(dp(c, 68));
            String hint = AppText.get(hints[index]);
            tile.setContentDescription(names[index] + ", " + hint);
            TextView title = text(c, names[index], 13, INK, true);
            TextView subtitle = text(c, hint, 11, SOFT, false);
            title.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            subtitle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            add(tile, title, 0);
            add(tile, subtitle, 4);
            filterStyle(tile, CaptureProfile.at(selectedId) == initial);
            click(tile, () -> {
                for (int i = 0; i < tiles.length; i++) filterStyle(tiles[i], i == (selectedId == CaptureProfile.NATIVE_ID ? 0 : 1));
                choice.selected(selectedId);
            });
            LinearLayout.LayoutParams area = new LinearLayout.LayoutParams(0, -1, 1);
            if (index != 0) area.leftMargin = dp(c, 8);
            row.addView(tile, area);
        }
        return row;
    }

    private static void filterStyle(LinearLayout tile, boolean active) {
        tile.setSelected(active);
        tile.setBackground(new RippleDrawable(ColorStateList.valueOf(0x2383efc4),
                surface(tile.getContext(), active ? CONTROL : CARD, BORDER, 14), null));
        ((TextView) tile.getChildAt(0)).setTextColor(active ? LIME : INK);
    }

    static LinearLayout pills(Context c, String[] labels, int[] values, int initial, Choose action) {
        LinearLayout row = new LinearLayout(c);
        int p = dp(c, 3);
        row.setPadding(p, p, p, p);
        row.setBackground(bg(c, DARK, 13));
        TextView[] segments = new TextView[labels.length];
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            TextView view = button(c, labels[i], initial == values[i], () -> {
                for (int j = 0; j < segments.length; j++) {
                    segments[j].setSelected(j == index);
                    buttonStyle(segments[j], j == index);
                }
                action.selected(values[index]);
            });
            segments[i] = view;
            view.setSelected(initial == values[i]);
            view.setPadding(p, p, p, p);
            view.setTextSize(14);
            view.setMinHeight(dp(c, 44));
            LinearLayout.LayoutParams space = new LinearLayout.LayoutParams(0, -2, 1);
            if (i > 0) space.leftMargin = p;
            row.addView(view, space);
        }
        return row;
    }

    /**
     * Non-modal, in-panel choice grid for accessibility overlays. Unlike AlertDialog,
     * it never requests window focus from the captured game.
     */
    static LinearLayout pillGrid(Context c, String[] labels, int[] values, int initial,
            Choose action, int columns) {
        LinearLayout root = vertical(c);
        GridLayout grid = new GridLayout(c);
        int columnCount = Math.max(2, columns);
        grid.setColumnCount(columnCount);
        grid.setUseDefaultMargins(false);
        TextView[] chips = new TextView[labels.length];
        for (int i = 0; i < labels.length; i++) {
            final int selectedIndex = i;
            TextView chip = text(c, labels[i], 12, INK, true);
            chip.setGravity(Gravity.CENTER);
            chip.setSingleLine(true);
            chip.setMinHeight(dp(c, 40));
            chip.setPadding(dp(c, 4), dp(c, 6), dp(c, 4), dp(c, 6));
            chip.setSelected(values[i] == initial);
            chip.setContentDescription(labels[i]);
            buttonStyle(chip, values[i] == initial);
            chips[i] = chip;
            click(chip, () -> {
                for (int j = 0; j < chips.length; j++) {
                    boolean selected = j == selectedIndex;
                    chips[j].setSelected(selected);
                    buttonStyle(chips[j], selected);
                }
                action.selected(values[selectedIndex]);
            });
            GridLayout.LayoutParams params = new GridLayout.LayoutParams(
                    GridLayout.spec(i / columnCount),
                    GridLayout.spec(i % columnCount, 1, 1f));
            params.width = 0;
            params.height = dp(c, 40);
            int margin = dp(c, 3);
            params.setMargins(margin, margin, margin, margin);
            grid.addView(chip, params);
        }
        root.addView(grid, new LinearLayout.LayoutParams(-1, -2));
        return root;
    }

    static LinearLayout choice(Context c, String label, String[] labels, int[] values, int initial, Choose action) {
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(c, 48));
        row.setBackground(touch(c));
        TextView title = text(c, label, 15, INK, true);
        row.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        int[] current = { index(values, initial) };
        TextView value = text(c, labels[current[0]], 14, LIME, false);
        value.setGravity(Gravity.END);
        value.setMaxWidth(dp(c, 142));
        row.addView(value, new LinearLayout.LayoutParams(-2, -2));
        TextView arrow = text(c, "›", 24, SOFT, false);
        LinearLayout.LayoutParams icon = new LinearLayout.LayoutParams(-2, -2);
        icon.leftMargin = dp(c, 8);
        row.addView(arrow, icon);
        row.setContentDescription(label + ", " + labels[current[0]]);
        click(row, () -> picker(c, label, labels, current[0], selected -> {
            current[0] = selected;
            value.setText(labels[selected]);
            row.setContentDescription(label + ", " + labels[selected]);
            action.selected(values[selected]);
        }));
        return row;
    }

    static TextView options(Context c, String label, String[] labels, int[] values, int initial, Choose action) {
        TextView[] button = new TextView[1];
        int[] current = { index(values, initial) };
        button[0] = button(c, label + "  ·  " + labels[current[0]], false, () ->
                picker(c, label, labels, current[0], selection -> {
                    current[0] = selection;
                    button[0].setText(label + "  ·  " + labels[selection]);
                    action.selected(values[selection]);
                }));
        return button[0];
    }

    private static void picker(Context c, String title, String[] choices, int current, Choose select) {
        try {
            new AlertDialog.Builder(c).setTitle(title)
                    .setSingleChoiceItems(choices, current, (dialog, position) -> {
                        try {
                            select.selected(position);
                        } catch (RuntimeException error) {
                            Log.e("MotionFG", "Choice action failed: " + title, error);
                            Toast.makeText(c, R.string.setting_could_not_be_applied, Toast.LENGTH_SHORT).show();
                        } finally {
                            dialog.dismiss();
                        }
                    }).setNegativeButton(AppText.get(R.string.cancel), null).show();
        } catch (RuntimeException error) {
            Log.e("MotionFG", "Could not show choice dialog: " + title, error);
            Toast.makeText(c, R.string.setting_could_not_be_applied, Toast.LENGTH_SHORT).show();
        }
    }

    static Switch switcher(Context c, String title, boolean initial, Toggle change) {
        Switch s = new Switch(c);
        s.setShowText(false);
        s.setContentDescription(title);
        s.setMinHeight(dp(c, 48));
        s.setThumbTintList(new ColorStateList(new int[][] { { android.R.attr.state_checked }, {} },
                new int[] { LIME, SOFT }));
        s.setTrackTintList(new ColorStateList(new int[][] { { android.R.attr.state_checked }, {} },
                new int[] { 0xff32685e, 0xff3b4657 }));
        s.setChecked(initial);
        // Re-install the same listener after a rollback so every failure keeps the
        // same protection; a weaker replacement listener would leave the switch
        // visually disagreeing with the model after a second failed apply.
        final CompoundButton.OnCheckedChangeListener[] listener = new CompoundButton.OnCheckedChangeListener[1];
        listener[0] = (button, checked) -> {
            try {
                change.selected(checked);
            } catch (RuntimeException error) {
                Log.e("MotionFG", "Switch action failed: " + title, error);
                Toast.makeText(c, R.string.setting_could_not_be_applied, Toast.LENGTH_SHORT).show();
                s.setOnCheckedChangeListener(null);
                s.setChecked(!checked);
                s.setOnCheckedChangeListener(listener[0]);
            }
        };
        s.setOnCheckedChangeListener(listener[0]);
        return s;
    }

    static LinearLayout switchRow(Context c, String title, String hint, Switch control) {
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(touch(c));
        LinearLayout wording = vertical(c);
        wording.setPadding(0, dp(c, 8), dp(c, 10), dp(c, 8));
        wording.addView(text(c, title, 15, INK, true));
        if (hint != null) add(wording, note(c, hint), 5);
        row.addView(wording, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(control, new LinearLayout.LayoutParams(-2, -2));
        wording.setOnClickListener(v -> {
            if (control.isEnabled()) control.toggle();
        });
        return row;
    }

    private static int index(int[] values, int value) {
        for (int i = 0; i < values.length; i++) if (values[i] == value) return i;
        return 0;
    }

    private static final class Icon extends View {
        private final Paint outline = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int kind;

        Icon(Context context, int kind, int color) {
            super(context);
            this.kind = kind;
            outline.setColor(color);
            outline.setStyle(Paint.Style.STROKE);
            outline.setStrokeWidth(1.65f);
            outline.setStrokeJoin(Paint.Join.ROUND);
            outline.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override protected void onDraw(Canvas c) {
            c.save();
            c.scale(getWidth() / 24f, getHeight() / 24f);
            switch (kind) {
                case GAME:
                    c.drawRoundRect(3, 7, 21, 17, 4, 4, outline);
                    c.drawLine(6, 12, 11, 12, outline);
                    c.drawLine(8.5f, 9.5f, 8.5f, 14.5f, outline);
                    c.drawCircle(16.6f, 11, 0.6f, outline);
                    c.drawCircle(18.2f, 13.2f, 0.6f, outline);
                    break;
                case VIDEO:
                    c.drawRoundRect(3, 5, 21, 19, 3, 3, outline);
                    c.drawLine(10, 9, 15, 12, outline);
                    c.drawLine(15, 12, 10, 15, outline);
                    c.drawLine(10, 15, 10, 9, outline);
                    break;
            }
            c.restore();
        }
    }
}
