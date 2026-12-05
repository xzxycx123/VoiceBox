package app.voicebox;

import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.Locale;
import java.util.function.IntConsumer;

final class ButtonColorDialog {
    private static final int[] COLORS = {
            VoiceSettings.DEFAULT_BUTTON_COLOR, 0xff2163d6, 0xff7754bd, 0xffbb3049,
            0xffea8532, 0xfffdd66f, 0xfff2f4f6, 0xff18262b
    };
    private static final String[] NAMES = {"青绿", "蓝", "紫", "红", "橙", "黄", "白", "深灰"};

    static void show(Context context, int initial, IntConsumer save) {
        ScrollView scroll = new ScrollView(context);
        LinearLayout body = Ui.column(context);
        Ui.padding(body, 16, 4, 16, 8);
        scroll.addView(body, -1, -2);
        TextView preview = Ui.text(context, hex(initial), 14, Ui.contrastText(initial), true);
        preview.setGravity(Gravity.CENTER);
        body.addView(preview, -1, Ui.dp(context, 38));

        LinearLayout presets = Ui.row(context);
        body.addView(presets, -1, Ui.dp(context, 45));
        SeekBar red = channel(body, "红", 0xffb93440, Color.red(initial));
        SeekBar green = channel(body, "绿", 0xff087a66, Color.green(initial));
        SeekBar blue = channel(body, "蓝", 0xff2163d6, Color.blue(initial));
        Runnable update = () -> {
            int color = read(red, green, blue);
            preview.setText(hex(color));
            preview.setTextColor(Ui.contrastText(color));
            preview.setBackground(Ui.background(context, color, 10, Ui.LINE));
        };
        SeekBar.OnSeekBarChangeListener listener = new SeekBar.OnSeekBarChangeListener() {
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean user) { update.run(); }
        };
        red.setOnSeekBarChangeListener(listener);
        green.setOnSeekBarChangeListener(listener);
        blue.setOnSeekBarChangeListener(listener);
        for (int i = 0; i < COLORS.length; i++) {
            int color = COLORS[i];
            TextView swatch = Ui.text(context, "", 12, Ui.contrastText(color), false);
            swatch.setContentDescription(NAMES[i]);
            swatch.setFocusable(true);
            swatch.setBackground(Ui.background(context, color, 8, Ui.LINE));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, Ui.dp(context, 32), 1);
            if (i > 0) params.leftMargin = Ui.dp(context, 5);
            presets.addView(swatch, params);
            swatch.setOnClickListener(view -> {
                red.setProgress(Color.red(color));
                green.setProgress(Color.green(color));
                blue.setProgress(Color.blue(color));
            });
        }
        update.run();
        new AlertDialog.Builder(context).setTitle("按钮颜色")
                .setView(scroll)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (dialog, which) -> save.accept(read(red, green, blue)))
                .show();
    }

    static String hex(int color) {
        return String.format(Locale.ROOT, "#%06X", color & 0x00ffffff);
    }

    private static int read(SeekBar red, SeekBar green, SeekBar blue) {
        return Color.rgb(red.getProgress(), green.getProgress(), blue.getProgress());
    }

    private static SeekBar channel(LinearLayout body, String title, int color, int value) {
        Context context = body.getContext();
        LinearLayout row = Ui.row(context);
        row.addView(Ui.text(context, title, 13, Ui.INK, true), Ui.dp(context, 24), -1);
        SeekBar seek = new SeekBar(context);
        seek.setContentDescription(title + "色");
        seek.setMax(255);
        seek.setProgress(value);
        seek.setProgressTintList(ColorStateList.valueOf(color));
        seek.setThumbTintList(ColorStateList.valueOf(color));
        row.addView(seek, new LinearLayout.LayoutParams(0, -1, 1));
        body.addView(row, -1, Ui.dp(context, 38));
        return seek;
    }

    private ButtonColorDialog() {}
}
