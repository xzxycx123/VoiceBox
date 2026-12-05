package app.voicebox;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.PointF;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.LinearLayout;
import android.widget.HorizontalScrollView;
import android.widget.TextView;

import java.util.List;
import java.util.function.Consumer;

final class Ui {
    static final int INK = 0xff192721;
    static final int MUTED = 0xff516660;
    static final int GREEN = 0xff087a66;
    static final int PALE = 0xffdceee8;
    static final int LINE = 0xffdbe5df;
    static final int PAPER = 0xfff3f6f3;
    static final int PANEL = Color.WHITE;

    static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static TextView text(Context context, String value, float sp, int color, boolean bold) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextColor(color);
        view.setTextSize(sp);
        view.setGravity(Gravity.CENTER_VERTICAL);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    static GradientDrawable background(Context context, int color, int radius, int stroke) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(context, radius));
        if (stroke != 0) shape.setStroke(dp(context, 1), stroke);
        return shape;
    }

    static void buttonStyle(TextView view, int background, int foreground, int radius) {
        Context context = view.getContext();
        view.setTextColor(foreground);
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x24478275),
                background(context, background, radius, 0), null));
    }

    static TextView button(Context context, String title, boolean primary) {
        TextView view = text(context, title, 13, primary ? Color.WHITE : GREEN, true);
        view.setGravity(Gravity.CENTER);
        view.setMinHeight(dp(context, 44));
        padding(view, 12, 0, 12, 0);
        buttonStyle(view, primary ? GREEN : PALE, primary ? Color.WHITE : GREEN, 12);
        view.setFocusable(true);
        return view;
    }

    static LinearLayout column(Context context) {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    static LinearLayout row(Context context) {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    static void padding(View view, int left, int top, int right, int bottom) {
        Context c = view.getContext();
        view.setPadding(dp(c, left), dp(c, top), dp(c, right), dp(c, bottom));
    }

    static void gap(LinearLayout column, int height) {
        column.addView(new View(column.getContext()), 1, dp(column.getContext(), height));
    }

    static void line(LinearLayout column) {
        View line = new View(column.getContext());
        line.setBackgroundColor(LINE);
        column.addView(line, -1, dp(column.getContext(), 1));
    }

    static void ellipsize(TextView view) {
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
    }

    static HorizontalScrollView buttonTabs(Context context, List<VoiceSettings.Button> buttons,
                                           VoiceLibrary library, int selected,
                                           Consumer<VoiceSettings.Button> onSelect) {
        HorizontalScrollView scroll = new HorizontalScrollView(context);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout tabs = row(context);
        scroll.addView(tabs);
        for (int index = 0; index < buttons.size(); index++) {
            VoiceSettings.Button item = buttons.get(index);
            boolean active = item.id == selected;
            TextView tab = button(context, (index + 1) + " · " + item.label(library), active);
            tab.setMaxWidth(dp(context, 160));
            ellipsize(tab);
            tab.setSelected(active);
            tab.setOnClickListener(v -> onSelect.accept(item));
            LinearLayout.LayoutParams margin = new LinearLayout.LayoutParams(-2, dp(context, 38));
            margin.rightMargin = dp(context, 6);
            tabs.addView(tab, margin);
            if (active) scroll.post(() -> scroll.smoothScrollTo(tab.getLeft(), 0));
        }
        return scroll;
    }

    static TextView floatButton(Context context) {
        TextView button = text(context, "", 14, Color.WHITE, true);
        button.setGravity(Gravity.CENTER);
        padding(button, 6, 0, 6, 0);
        ellipsize(button);
        button.setFocusable(true);
        return button;
    }

    static void updateFloatButton(TextView button, VoiceSettings.Button settings, VoiceLibrary library,
                                  boolean playing, boolean editing) {
        String label = settings.label(library);
        button.setText(label);
        button.setContentDescription(editing ? "拖动 " + label : playing ? "停止 " + label : "播放 " + label);
        int color = settings.color();
        int base = playing ? Color.rgb(Color.red(color) * 3 / 4, Color.green(color) * 3 / 4,
                Color.blue(color) * 3 / 4) : color;
        int alpha = Math.round(settings.opacity() * 255f / 100);
        GradientDrawable shape = background(button.getContext(), base, 100,
                editing ? 0xff83baff : 0x66ffffff);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33ffffff), shape, null));
        button.setAlpha(alpha / 255f);
        button.setTextColor(contrastText(base));
        button.setTextSize(Math.max(9, Math.min(20, settings.size() * .25f)));
        int inset = Math.min(6, Math.max(2, settings.size() / 10));
        padding(button, inset, 0, inset, 0);
    }

    static int contrastText(int background) {
        return Color.luminance(background) >= .179f ? Color.BLACK : Color.WHITE;
    }

    static int floatWidth(Context context, VoiceSettings.Button settings) {
        return dp(context, settings.size() * (settings.oval() ? 1.58f : 1));
    }

    static int floatHeight(Context context, VoiceSettings.Button settings) {
        return dp(context, settings.size());
    }

    static int atFraction(int minimum, int span, float fraction) {
        return minimum + Math.round(Math.max(0, span) * fraction);
    }

    static PointF fractions(Rect bounds, int width, int height, float left, float top) {
        return new PointF(fraction(left - bounds.left, bounds.width() - width),
                fraction(top - bounds.top, bounds.height() - height));
    }

    static float fraction(float offset, int available) {
        return available > 0 ? Math.min(1, Math.max(0, offset / available)) : 0;
    }

    interface DragTarget {
        boolean enabled();
        void begin();
        void move(float dx, float dy);
        void finish(boolean cancelled);
    }

    static void draggable(View view, DragTarget target) {
        int slop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
        view.setOnTouchListener(new View.OnTouchListener() {
            private float x;
            private float y;
            private boolean armed;
            private boolean moved;

            @Override public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        armed = target.enabled();
                        if (!armed) return false;
                        x = event.getRawX();
                        y = event.getRawY();
                        moved = false;
                        target.begin();
                        v.setPressed(true);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (!armed) return false;
                        float dx = event.getRawX() - x;
                        float dy = event.getRawY() - y;
                        if (moved || Math.hypot(dx, dy) > slop) {
                            moved = true;
                            v.setPressed(false);
                            target.move(dx, dy);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (!armed) return false;
                        boolean cancelled = event.getActionMasked() == MotionEvent.ACTION_CANCEL;
                        armed = false;
                        v.setPressed(false);
                        if (moved) target.finish(cancelled);
                        else if (!cancelled) v.performClick();
                        return true;
                    default:
                        return armed;
                }
            }
        });
    }

    private Ui() {}
}
