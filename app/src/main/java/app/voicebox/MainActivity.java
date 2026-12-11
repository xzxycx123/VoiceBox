package app.voicebox;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PointF;
import android.graphics.Rect;
import android.graphics.Insets;
import android.graphics.drawable.ColorDrawable;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.IntConsumer;

public final class MainActivity extends Activity {
    private static final int OVERLAY_PERMISSION = 21;
    private static final int NOTIFICATION_PERMISSION = 22;
    private static final int IMPORT_AUDIO = 23;
    private static final Executor AUDIO_IMPORTS = Executors.newSingleThreadExecutor();
    private VoiceSettings settings;
    private VoiceLibrary library;
    private ClipPlayer player;
    private FrameLayout root;
    private LinearLayout toolbar;
    private ScrollView panel;
    private final List<ButtonPreview> previews = new ArrayList<>();
    private List<VoiceSettings.Button> buttons;
    private VoiceSettings.Button active;
    private TextView dock;
    private TextView sessionButton;
    private TextView panelButton;
    private Float dockDraft;
    private final Rect cutout = new Rect();
    private List<Rect> cutoutAreas = Collections.emptyList();
    private boolean collapsed;
    private int playingId;
    private int pendingImportButton;
    private int returnToPicker;
    private String returnToCategory;
    private boolean resumed;
    private boolean editorVisible;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        settings = new VoiceSettings(this);
        library = new VoiceLibrary(this);
        player = new ClipPlayer(this);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        if (state != null) {
            collapsed = state.getBoolean("collapsed");
            pendingImportButton = state.getInt("pendingImportButton");
        }
        applyOrientation();
        buildEditor();
        immersive();
    }

    @Override protected void onStart() {
        super.onStart();
        editorVisible = true;
        OverlayService.setEditorOpen(true);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (settings.overlayEnabled() && !OverlayService.running() && Settings.canDrawOverlays(this)) {
            launchOverlayService();
        }
        refreshSession();
        library.reloadImported(this);
        reloadButtons();
        immersive();
        resumePicker();
    }

    @Override protected void onPause() {
        resumed = false;
        super.onPause();
    }

    @Override protected void onStop() {
        editorVisible = false;
        player.stop();
        playingId = 0;
        updatePreviews();
        if (pendingImportButton == 0) OverlayService.setEditorOpen(false);
        super.onStop();
    }

    @Override protected void onDestroy() {
        if (isFinishing() && pendingImportButton != 0) OverlayService.setEditorOpen(false);
        super.onDestroy();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("collapsed", collapsed);
        state.putInt("pendingImportButton", pendingImportButton);
        super.onSaveInstanceState(state);
    }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        clearDrafts();
        if (panel != null) populatePanel();
        updatePreviews();
        immersive();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) immersive();
    }

    private void applyOrientation() {
        setRequestedOrientation(settings.portraitEditor()
                ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
    }

    @SuppressWarnings("deprecation")
    private void immersive() {
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                controller.hide(WindowInsets.Type.systemBars());
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    private void buildEditor() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Ui.PAPER);
        root.addView(new Grid(), -1, -1);
        buildToolbar();
        buildPanel();
        buildDockPreview();
        reloadButtons();
        root.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (r - l != oldR - oldL || b - t != oldB - oldT) {
                clearDrafts();
                layoutEditor();
            }
        });
        if (Build.VERSION.SDK_INT >= 28) root.setOnApplyWindowInsetsListener((view, insets) -> {
            DisplayCutout display = insets.getDisplayCutout();
            Rect next = display == null ? new Rect() : new Rect(display.getSafeInsetLeft(),
                    display.getSafeInsetTop(), display.getSafeInsetRight(), display.getSafeInsetBottom());
            List<Rect> areas = display == null ? Collections.emptyList() : display.getBoundingRects();
            if (!cutout.equals(next) || !cutoutAreas.equals(areas)) {
                cutout.set(next);
                cutoutAreas = areas;
                layoutEditor();
            }
            return insets;
        });
        setContentView(root);
        setCollapsed(collapsed);
    }

    private void reloadButtons() {
        buttons = settings.buttons();
        active = buttons.get(0);
        for (VoiceSettings.Button button : buttons) {
            if (button.id == settings.activeId()) active = button;
        }
        boolean same = previews.size() == buttons.size();
        for (int i = 0; same && i < buttons.size(); i++) same = previews.get(i).button.id == buttons.get(i).id;
        if (!same) {
            for (ButtonPreview preview : previews) root.removeView(preview.view);
            previews.clear();
            for (VoiceSettings.Button button : buttons) previews.add(new ButtonPreview(button));
        }
        populatePanel();
        updatePreviews();
    }

    private void clearDrafts() {
        dockDraft = null;
        for (ButtonPreview preview : previews) preview.draft = null;
    }

    private final class ButtonPreview {
        final VoiceSettings.Button button;
        final TextView view;
        PointF draft;

        ButtonPreview(VoiceSettings.Button button) {
            this.button = button;
            view = Ui.floatButton(MainActivity.this);
            view.setOnClickListener(v -> editButton(button));
            Ui.draggable(view, new Ui.DragTarget() {
                private int startX;
                private int startY;
                private boolean inLandscape;
                @Override public boolean enabled() { return true; }
                @Override public void begin() {
                    FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) view.getLayoutParams();
                    startX = params.leftMargin;
                    startY = params.topMargin;
                    inLandscape = landscape();
                }
                @Override public void move(float dx, float dy) {
                    if (inLandscape != landscape()) return;
                    draft = Ui.fractions(canvasBounds(), Ui.floatWidth(MainActivity.this, button),
                            Ui.floatHeight(MainActivity.this, button), startX + dx, startY + dy);
                    placePreviews();
                }
                @Override public void finish(boolean cancelled) {
                    if (!cancelled && draft != null && inLandscape == landscape()) button.savePosition(inLandscape, draft);
                    draft = null;
                    placePreviews();
                }
            });
            root.addView(view, new FrameLayout.LayoutParams(1, 1));
        }
    }

    private void buildDockPreview() {
        dock = DockEdge.createHandle(this, null);
        dock.setElevation(Ui.dp(this, 12));
        dock.setOnClickListener(v -> setCollapsed(false));
        Ui.draggable(dock, new Ui.DragTarget() {
            private DockEdge edge;
            private Rect start;
            private boolean inLandscape;
            @Override public boolean enabled() { return true; }
            @Override public void begin() {
                inLandscape = landscape();
                edge = settings.edge(inLandscape);
                start = edge.frame(MainActivity.this, dockBounds(), settings.dockPosition(inLandscape), cutoutAreas);
            }
            @Override public void move(float dx, float dy) {
                if (inLandscape != landscape()) return;
                dockDraft = edge.draggedPosition(dockBounds(), start, dx, dy);
                placePreviews();
            }
            @Override public void finish(boolean cancelled) {
                if (!cancelled && dockDraft != null && inLandscape == landscape()) {
                    settings.saveDockPosition(inLandscape, dockDraft);
                }
                dockDraft = null;
                placePreviews();
            }
        });
        root.addView(dock, new FrameLayout.LayoutParams(1, 1));
    }

    private void buildToolbar() {
        toolbar = Ui.row(this);
        toolbar.setElevation(Ui.dp(this, 9));
        toolbar.setBackground(Ui.background(this, Ui.PANEL, 16, Ui.LINE));
        Ui.padding(toolbar, 10, 0, 6, 0);
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_voicebox);
        toolbar.addView(icon, Ui.dp(this, 20), Ui.dp(this, 20));
        TextView title = Ui.text(this, "语音盒", 15, Ui.INK, true);
        Ui.padding(title, 6, 0, 4, 0);
        Ui.ellipsize(title);
        toolbar.addView(title, new LinearLayout.LayoutParams(0, -1, 1));
        panelButton = Ui.button(this, "收起设置", false);
        toolbar.addView(panelButton, -2, Ui.dp(this, 38));
        panelButton.setOnClickListener(v -> setCollapsed(!collapsed));
        sessionButton = Ui.button(this, "开启悬浮窗", true);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, Ui.dp(this, 38));
        params.leftMargin = Ui.dp(this, 6);
        toolbar.addView(sessionButton, params);
        sessionButton.setOnClickListener(v -> toggleSession());
        root.addView(toolbar, new FrameLayout.LayoutParams(-1, Ui.dp(this, 44)));
    }

    private void buildPanel() {
        panel = new ScrollView(this);
        panel.setScrollIndicators(View.SCROLL_INDICATOR_TOP | View.SCROLL_INDICATOR_BOTTOM);
        panel.setBackground(Ui.background(this, Ui.PANEL, 18, Ui.LINE));
        panel.setElevation(Ui.dp(this, 8));
        root.addView(panel, new FrameLayout.LayoutParams(-1, 1));
    }

    private void populatePanel() {
        populatePanel(true);
    }

    private void editButton(VoiceSettings.Button button) {
        settings.select(button);
        active = button;
        setCollapsed(false);
        populatePanel(false);
        updatePreviews();
    }

    private void populatePanel(boolean keepScroll) {
        if (active == null) return;
        int scroll = keepScroll ? panel.getScrollY() : 0;
        panel.removeAllViews();
        LinearLayout content = Ui.column(this);
        Ui.padding(content, 14, 10, 14, 14);
        panel.addView(content);
        LinearLayout heading = Ui.row(this);
        TextView headingText = Ui.text(this, "播放按钮", 17, Ui.INK, true);
        heading.addView(headingText, new LinearLayout.LayoutParams(0, Ui.dp(this, 44), 1));
        TextView add = Ui.button(this, "+ 新增按钮", true);
        heading.addView(add);
        add.setOnClickListener(v -> {
            VoiceSettings.Button button = settings.addButton();
            reloadButtons();
            chooseClip(button);
        });
        content.addView(heading, -1, -2);
        content.addView(Ui.buttonTabs(this, buttons, library, active.id, this::editButton),
                -1, Ui.dp(this, 42));
        options(content, "方向", "横屏", "竖屏", settings.portraitEditor(), value -> {
            settings.values.edit().putBoolean("portrait", value).apply();
            applyOrientation();
        });
        buildDockOptions(content);
        Ui.gap(content, 4);
        Ui.line(content);
        VoiceSettings.Button button = active;
        VoiceLibrary.Clip clip = library.selected(button.selected());
        LinearLayout binding = settingRow(content, "绑定语音");
        actionButton(binding, clip == null ? "无语音" : clip.title(), () -> chooseClip(button));
        TextView audition = Ui.button(this, "试听", false);
        audition.setContentDescription("试听 " + button.label(library));
        audition.setEnabled(clip != null);
        audition.setOnClickListener(v -> play(button, clip));
        LinearLayout.LayoutParams auditionParams = new LinearLayout.LayoutParams(-2, Ui.dp(this, 42));
        auditionParams.leftMargin = Ui.dp(this, 6);
        binding.addView(audition, auditionParams);
        slider(content, "语音音量", button.volume(), 0, 100, "%", volume -> {
            button.saveVolume(volume);
            if (playingId == button.id) player.setVolume(volume);
        });
        systemVolumeRow(content);
        actionRow(content, "编辑文字", button.label(library), () -> editLabel(button));
        slider(content, "大小", button.size(), VoiceSettings.MIN_BUTTON_SIZE,
                VoiceSettings.MAX_BUTTON_SIZE, " dp", button::saveSize);
        slider(content, "透明度", 100 - button.opacity(), 0, VoiceSettings.MAX_BUTTON_TRANSPARENCY,
                "%", amount -> button.saveOpacity(100 - amount));
        TextView color = actionRow(content, "按钮颜色", ButtonColorDialog.hex(button.color()), () ->
                ButtonColorDialog.show(this, button.color(), chosen -> {
                    button.saveColor(chosen);
                    populatePanel();
                    updatePreviews();
                }));
        Ui.buttonStyle(color, button.color(), Ui.contrastText(button.color()), 12);
        options(content, "形状", "圆形", "椭圆形", button.oval(), value -> {
            button.saveOval(value);
            updatePreviews();
        });
        if (landscape()) {
            toggle(content, "竖屏时隐藏", button.hidePortrait(), button::saveHidePortrait);
        } else if (button.hidePortrait()) {
            content.addView(Ui.text(this, "此按钮在竖屏隐藏，可在横屏编辑页修改。", 12, Ui.MUTED, false), -1, Ui.dp(this, 35));
        }
        LinearLayout actions = settingRow(content, "位置");
        TextView reset = Ui.button(this, "重置位置", false);
        actions.addView(reset, new LinearLayout.LayoutParams(0, Ui.dp(this, 42), 1));
        reset.setOnClickListener(v -> {
            button.resetPosition(landscape());
            placePreviews();
        });
        if (buttons.size() > 1) {
            TextView delete = Ui.button(this, "删除按钮", false);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, Ui.dp(this, 42), 1);
            params.leftMargin = Ui.dp(this, 6);
            actions.addView(delete, params);
            delete.setOnClickListener(v -> new AlertDialog.Builder(this)
                    .setMessage("删除「" + button.label(library) + "」按钮？")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("删除", (dialog, which) -> {
                        settings.deleteButton(button);
                        reloadButtons();
                    }).show());
        }
        Ui.gap(content, 6);
        Ui.line(content);
        String speakerLabel = Build.VERSION.SDK_INT >= 28 ? "优先扬声器输出" : "扬声器优先需 Android 9+";
        Switch speaker = toggle(content, speakerLabel, settings.speaker(), checked ->
                settings.values.edit().putBoolean("speaker", checked).apply());
        speaker.setEnabled(Build.VERSION.SDK_INT >= 28);
        actionRow(content, "后台保活", batteryExempt() ? "已关闭电池优化" : "打开系统设置",
                this::showBackgroundSettings);
        TextView hint = Ui.text(this, "点按预览按钮可编辑，拖动可定位。窄入口可沿所选边缘拖动。",
                12, Ui.MUTED, false);
        Ui.padding(hint, 0, 6, 0, 0);
        content.addView(hint, -1, -2);
        if (scroll > 0) panel.post(() -> panel.scrollTo(0, scroll));
        else panel.scrollTo(0, 0);
    }

    private void buildDockOptions(LinearLayout content) {
        LinearLayout row = settingRow(content, "侧边入口");
        for (DockEdge edge : DockEdge.values()) {
            TextView place = Ui.button(this, edge.label, edge == settings.edge(landscape()));
            Ui.padding(place, 2, 0, 2, 0);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, Ui.dp(this, 40), 1);
            if (edge != DockEdge.LEFT) params.leftMargin = Ui.dp(this, 4);
            row.addView(place, params);
            place.setOnClickListener(v -> {
                settings.saveEdge(landscape(), edge);
                dockDraft = null;
                populatePanel();
                placePreviews();
            });
        }
    }

    private interface ToggleAction { void change(boolean value); }

    private LinearLayout settingRow(LinearLayout parent, String name) {
        LinearLayout row = Ui.row(this);
        TextView label = Ui.text(this, name, 13, Ui.INK, true);
        row.addView(label, Ui.dp(this, 74), Ui.dp(this, 44));
        parent.addView(row, -1, -2);
        return row;
    }

    private void options(LinearLayout parent, String name, String left, String right,
                         boolean second, ToggleAction action) {
        LinearLayout row = settingRow(parent, name);
        TextView first = Ui.button(this, left, !second);
        TextView last = Ui.button(this, right, second);
        row.addView(first, new LinearLayout.LayoutParams(0, Ui.dp(this, 42), 1));
        LinearLayout.LayoutParams rightParams = new LinearLayout.LayoutParams(0, Ui.dp(this, 42), 1);
        rightParams.leftMargin = Ui.dp(this, 6);
        row.addView(last, rightParams);
        ToggleAction update = useSecond -> {
            first.setSelected(!useSecond);
            last.setSelected(useSecond);
            Ui.buttonStyle(first, useSecond ? Ui.PALE : Ui.GREEN, useSecond ? Ui.GREEN : Color.WHITE, 12);
            Ui.buttonStyle(last, useSecond ? Ui.GREEN : Ui.PALE, useSecond ? Color.WHITE : Ui.GREEN, 12);
        };
        update.change(second);
        first.setOnClickListener(v -> { update.change(false); action.change(false); });
        last.setOnClickListener(v -> { update.change(true); action.change(true); });
    }

    private SeekBar slider(LinearLayout parent, String name, int initial, int min, int max,
                           String suffix, IntConsumer save) {
        LinearLayout row = settingRow(parent, name);
        SeekBar bar = new SeekBar(this);
        bar.setMax(max - min);
        bar.setProgress(initial - min);
        bar.setContentDescription(name);
        row.addView(bar, new LinearLayout.LayoutParams(0, Ui.dp(this, 44), 1));
        TextView value = Ui.text(this, initial + suffix, 12, Ui.MUTED, true);
        value.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        row.addView(value, Ui.dp(this, 51), Ui.dp(this, 44));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onStartTrackingTouch(SeekBar b) {}
            @Override public void onStopTrackingTouch(SeekBar b) {}
            @Override public void onProgressChanged(SeekBar b, int progress, boolean user) {
                int amount = min + progress;
                value.setText(amount + suffix);
                if (user) {
                    save.accept(amount);
                    updatePreviews();
                }
            }
        });
        return bar;
    }

    private void systemVolumeRow(LinearLayout content) {
        AudioManager audio = getSystemService(AudioManager.class);
        int stream = AudioManager.STREAM_MUSIC;
        int minimum = Build.VERSION.SDK_INT >= 28 ? audio.getStreamMinVolume(stream) : 0;
        int maximum = audio.getStreamMaxVolume(stream);
        SeekBar bar = slider(content, "本机音量", audio.getStreamVolume(stream), minimum, maximum,
                " / " + maximum, volume -> audio.setStreamVolume(stream, volume, 0));
        bar.setEnabled(maximum > minimum && !audio.isVolumeFixed());
    }

    private TextView actionRow(LinearLayout parent, String label, String value, Runnable action) {
        return actionButton(settingRow(parent, label), value, action);
    }

    private TextView actionButton(LinearLayout row, String value, Runnable action) {
        TextView button = Ui.button(this, value, false);
        Ui.ellipsize(button);
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        row.addView(button, new LinearLayout.LayoutParams(0, Ui.dp(this, 42), 1));
        button.setOnClickListener(v -> action.run());
        return button;
    }

    private Switch toggle(LinearLayout parent, String title, boolean initial, ToggleAction action) {
        Switch toggle = new Switch(this);
        toggle.setText(title);
        toggle.setTextColor(Ui.INK);
        toggle.setTextSize(13);
        toggle.setChecked(initial);
        toggle.setOnCheckedChangeListener((view, checked) -> action.change(checked));
        parent.addView(toggle, -1, Ui.dp(this, 44));
        return toggle;
    }

    private void editLabel(VoiceSettings.Button button) {
        Dialog dialog = editingDialog();
        LinearLayout body = Ui.column(this);
        boolean compact = landscape();
        LinearLayout row = compact ? Ui.row(this) : Ui.column(this);
        body.addView(row, -1, -2);
        EditText input = new EditText(this);
        input.setSingleLine();
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_ACTION_DONE);
        input.setFilters(new InputFilter[] {new InputFilter.LengthFilter(60)});
        input.setText(button.label(library));
        input.setHint("编辑按钮文字");
        input.setContentDescription("编辑按钮文字");
        input.setTextSize(16);
        input.setBackground(Ui.background(this, Ui.PANEL, 10, Ui.GREEN));
        Ui.padding(input, 10, 0, 10, 0);
        row.addView(input, new LinearLayout.LayoutParams(compact ? 0 : -1, Ui.dp(this, 44), compact ? 1 : 0));
        LinearLayout actions = Ui.row(this);
        LinearLayout.LayoutParams controls = new LinearLayout.LayoutParams(-2, Ui.dp(this, 44));
        if (compact) {
            controls.leftMargin = Ui.dp(this, 6);
        } else {
            controls.topMargin = Ui.dp(this, 6);
            controls.gravity = Gravity.END;
        }
        row.addView(actions, controls);
        Runnable submit = () -> {
            String text = input.getText().toString().trim();
            if (button.customLabel().isEmpty() && text.equals(button.label(library))) text = "";
            saveLabel(button, text);
            dialog.dismiss();
        };
        addEditorAction(actions, "使用语音名", false, () -> {
            saveLabel(button, "");
            dialog.dismiss();
        });
        addEditorAction(actions, "取消", false, dialog::dismiss);
        addEditorAction(actions, "保存", true, submit);
        input.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            submit.run();
            return true;
        });
        input.requestFocus();
        input.selectAll();
        showEditor(dialog, body, true);
    }

    private void addEditorAction(LinearLayout actions, String title, boolean primary, Runnable action) {
        TextView control = Ui.button(this, title, primary);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, Ui.dp(this, 42));
        if (actions.getChildCount() > 0) params.leftMargin = Ui.dp(this, 5);
        actions.addView(control, params);
        control.setOnClickListener(v -> action.run());
    }

    private void saveLabel(VoiceSettings.Button button, String label) {
        button.saveLabel(label);
        populatePanel();
        updatePreviews();
    }

    private void chooseClip(VoiceSettings.Button button) {
        chooseClip(button, null);
    }

    private void chooseClip(VoiceSettings.Button button, String category) {
        Dialog dialog = editingDialog();
        LinearLayout body = Ui.column(this);
        LinearLayout heading = Ui.row(this);
        TextView headingText = Ui.text(this, "选择语音", 18, Ui.INK, true);
        heading.addView(headingText, new LinearLayout.LayoutParams(0, -1, 1));
        addEditorAction(heading, "导入音频", false, () -> startImport(button, dialog));
        addEditorAction(heading, "关闭", false, dialog::dismiss);
        body.addView(heading, -1, Ui.dp(this, 48));
        boolean wide = landscape() && root.getWidth() >= Ui.dp(this, 520);
        VoicePicker picker = new VoicePicker(this, library, button.selected(), true, wide, new VoicePicker.Actions() {
            @Override public void select(VoiceLibrary.Clip clip) {
                button.saveClip(clip);
                populatePanel();
                updatePreviews();
                dialog.dismiss();
            }
            @Override public void play(VoiceLibrary.Clip clip) { MainActivity.this.play(button, clip); }
        });
        body.addView(picker, new LinearLayout.LayoutParams(-1, 0, 1));
        if (category != null) picker.showCategory(category);
        picker.requestFocus();
        showEditor(dialog, body, false);
    }

    private Dialog editingDialog() {
        Dialog dialog = new Dialog(this, android.R.style.Theme_Material_Light_NoActionBar);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        return dialog;
    }

    private void showEditor(Dialog dialog, LinearLayout body, boolean keyboard) {
        body.setBackgroundColor(Ui.PAPER);
        Ui.padding(body, 14, 6, 14, 5);
        dialog.setContentView(body);
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Ui.PAPER));
        int ime = keyboard ? WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                : WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN;
        window.setSoftInputMode(ime
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
            body.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                body.setPadding(safe.left + Ui.dp(this, 14), safe.top + Ui.dp(this, 6),
                        safe.right + Ui.dp(this, 14), safe.bottom + Ui.dp(this, 5));
                return insets;
            });
        }
        dialog.show();
        window.setLayout(-1, -1);
    }

    private void startImport(VoiceSettings.Button button, Dialog dialog) {
        Intent documents = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("audio/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        pendingImportButton = button.id;
        try {
            startActivityForResult(documents, IMPORT_AUDIO);
            dialog.dismiss();
        } catch (android.content.ActivityNotFoundException | SecurityException error) {
            pendingImportButton = 0;
            Toast.makeText(this, "无法打开系统文件选择器", Toast.LENGTH_SHORT).show();
        }
    }

    private void finishImportSelection(int result, Intent data) {
        int id = pendingImportButton;
        pendingImportButton = 0;
        if (id == 0) return;
        if (!editorVisible) OverlayService.setEditorOpen(false);
        if (result != RESULT_OK || data == null) {
            returnToPicker = id;
            root.post(this::resumePicker);
            return;
        }
        Set<Uri> sources = new LinkedHashSet<>();
        if (data.getData() != null) sources.add(data.getData());
        ClipData multiple = data.getClipData();
        if (multiple != null) {
            for (int i = 0; i < multiple.getItemCount(); i++) {
                Uri uri = multiple.getItemAt(i).getUri();
                if (uri != null) sources.add(uri);
            }
        }
        if (sources.isEmpty()) {
            returnToPicker = id;
            root.post(this::resumePicker);
            return;
        }
        Toast.makeText(this, "正在导入音频", Toast.LENGTH_SHORT).show();
        Context context = getApplicationContext();
        AUDIO_IMPORTS.execute(() -> {
            int count = 0;
            for (Uri source : sources) {
                if (ImportedAudio.importFile(context, source)) count++;
            }
            int imported = count;
            runOnUiThread(() -> importedAudioReady(id, imported, sources.size()));
        });
    }

    private void importedAudioReady(int id, int count, int total) {
        if (isDestroyed() || isFinishing()) return;
        library.reloadImported(this);
        reloadButtons();
        String message = count == 0 ? "导入失败，请选择可播放的音频文件" :
                count == total ? "已导入 " + count + " 个音频" : "已导入 " + count + " 个，" + (total - count) + " 个失败";
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
        returnToPicker = id;
        returnToCategory = count > 0 ? ImportedAudio.CATEGORY : null;
        resumePicker();
    }

    private void resumePicker() {
        if (!resumed || returnToPicker == 0) return;
        VoiceSettings.Button target = active;
        for (VoiceSettings.Button button : buttons) {
            if (button.id == returnToPicker) target = button;
        }
        String category = returnToCategory;
        returnToPicker = 0;
        returnToCategory = null;
        chooseClip(target, category);
    }

    private void play(VoiceSettings.Button button, VoiceLibrary.Clip clip) {
        playingId = button.id;
        updatePreviews();
        player.play(clip, settings.speaker(), button.volume(), () -> {
            playingId = 0;
            updatePreviews();
        });
    }

    private boolean landscape() {
        return getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    private Rect edgeBounds() {
        return new Rect(cutout.left, cutout.top, root.getWidth() - cutout.right, root.getHeight() - cutout.bottom);
    }

    private Rect dockBounds() {
        return new Rect(0, 0, root.getWidth(), root.getHeight());
    }

    private Rect canvasBounds() {
        Rect bounds = edgeBounds();
        bounds.inset(Ui.dp(this, 8), Ui.dp(this, 8));
        return bounds;
    }

    private void layoutEditor() {
        if (root.getWidth() <= 0 || dock == null) return;
        Rect bounds = canvasBounds();
        int inset = Ui.dp(this, 4);
        int x = bounds.left + inset;
        int width = Math.max(1, bounds.width() - inset * 2);
        int headerHeight = Ui.dp(this, landscape() ? 44 : 48);
        attach(toolbar, x, bounds.top, width, headerHeight);
        int y = bounds.top + headerHeight + Ui.dp(this, 8);
        int panelWidth = landscape() ? Math.min(width, Ui.dp(this, 385)) : width;
        int height = Math.min(Ui.dp(this, landscape() ? 486 : 470), bounds.bottom - y);
        attach(panel, x, y, panelWidth, Math.max(1, height));
        placePreviews();
    }

    private void attach(View view, int x, int y, int width, int height) {
        if (view.getLayoutParams() instanceof FrameLayout.LayoutParams current
                && current.leftMargin == x && current.topMargin == y
                && current.width == width && current.height == height && current.gravity == (Gravity.TOP | Gravity.LEFT)) {
            return;
        }
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(width, height, Gravity.TOP | Gravity.LEFT);
        params.leftMargin = x;
        params.topMargin = y;
        view.setLayoutParams(params);
    }

    private void placePreviews() {
        if (dock == null || root.getWidth() == 0) return;
        Rect bounds = canvasBounds();
        boolean landscape = landscape();
        for (ButtonPreview preview : previews) {
            PointF position = preview.draft == null ? preview.button.position(landscape) : preview.draft;
            int width = Ui.floatWidth(this, preview.button);
            int height = Ui.floatHeight(this, preview.button);
            attach(preview.view, Ui.atFraction(bounds.left, bounds.width() - width, position.x),
                    Ui.atFraction(bounds.top, bounds.height() - height, position.y), width, height);
        }
        DockEdge edge = settings.edge(landscape);
        edge.style(dock, false, false);
        dock.setContentDescription("点按展开设置，沿屏幕边缘拖动可调整入口位置");
        Rect frame = edge.frame(this, dockBounds(),
                dockDraft == null ? settings.dockPosition(landscape) : dockDraft, cutoutAreas);
        attach(dock, frame.left, frame.top, frame.width(), frame.height());
    }

    private void updatePreviews() {
        for (ButtonPreview preview : previews) {
            Ui.updateFloatButton(preview.view, preview.button, library, preview.button.id == playingId, false);
            preview.view.setElevation(Ui.dp(this, preview.button.id == active.id ? 7 : 5));
            preview.view.setVisibility(preview.button.visibleIn(landscape()) ? View.VISIBLE : View.GONE);
            preview.view.setContentDescription(preview.button.label(library) + "，点按编辑或拖动定位");
        }
        placePreviews();
    }

    private void setCollapsed(boolean value) {
        collapsed = value;
        panel.setVisibility(value ? View.GONE : View.VISIBLE);
        panelButton.setText(value ? "展开设置" : "收起设置");
    }

    private void refreshSession() {
        boolean active = settings.overlayEnabled() && Settings.canDrawOverlays(this);
        sessionButton.setText(active ? "关闭悬浮窗" : "开启悬浮窗");
    }

    private void toggleSession() {
        if (settings.overlayEnabled() && Settings.canDrawOverlays(this)) {
            settings.saveOverlayEnabled(false);
            stopService(new Intent(this, OverlayService.class));
            refreshSession();
        } else if (!Settings.canDrawOverlays(this)) {
            startActivityForResult(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())), OVERLAY_PERMISSION);
        } else {
            startSession();
        }
    }

    private void startSession() {
        settings.saveOverlayEnabled(true);
        if (!launchOverlayService()) return;
        refreshSession();
        Toast.makeText(this, "已开启，返回桌面或进入游戏即可使用", Toast.LENGTH_SHORT).show();
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED && !settings.values.getBoolean("notificationAsked", false)) {
            settings.values.edit().putBoolean("notificationAsked", true).apply();
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_PERMISSION);
        }
    }

    private boolean launchOverlayService() {
        try {
            startForegroundService(new Intent(this, OverlayService.class));
            return true;
        } catch (RuntimeException error) {
            settings.saveOverlayEnabled(false);
            refreshSession();
            Toast.makeText(this, "无法开启悬浮窗", Toast.LENGTH_SHORT).show();
            return false;
        }
    }

    private boolean batteryExempt() {
        return getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName());
    }

    private void showBackgroundSettings() {
        String intro = batteryExempt() ? "语音盒已关闭电池优化。"
                : "在电池优化列表中找到语音盒，选择不优化。";
        new AlertDialog.Builder(this).setTitle("后台保活")
                .setMessage(intro + "如果手机提供后台耗电或自启动管理，也可在应用详情中调整。")
                .setNegativeButton("关闭", null)
                .setNeutralButton("应用详情", (dialog, which) -> openAppDetails())
                .setPositiveButton("电池优化", (dialog, which) -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                    } catch (android.content.ActivityNotFoundException | SecurityException error) {
                        openAppDetails();
                    }
                }).show();
    }

    private void openAppDetails() {
        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName())));
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == OVERLAY_PERMISSION && Settings.canDrawOverlays(this)) startSession();
        if (request == IMPORT_AUDIO) finishImportSelection(result, data);
    }

    private final class Grid extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        Grid() { super(MainActivity.this); }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int step = Ui.dp(MainActivity.this, 20);
            paint.setColor(0xffc8d9d0);
            for (int y = step / 2; y < getHeight(); y += step) {
                for (int x = step / 2; x < getWidth(); x += step) {
                    canvas.drawCircle(x, y, Ui.dp(MainActivity.this, 1), paint);
                }
            }
        }
    }
}
