package app.voicebox;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.PointF;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.Display;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.widget.LinearLayout;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class OverlayService extends Service implements DisplayManager.DisplayListener {
    private static final String CHANNEL = "voicebox_overlay";
    private static final String STOP = "app.voicebox.STOP_OVERLAY";
    private static final int NOTIFICATION = 33;
    private static final long MENU_IDLE_MS = 3_000;
    private static final float MENU_IDLE_OPACITY = .25f;
    private static OverlayService current;
    private static boolean editorOpen;

    private VoiceSettings settings;
    private VoiceLibrary library;
    private ClipPlayer player;
    private DisplayManager displays;
    private WindowManager windows;
    private Context overlayContext;
    private final List<QuickButton> quickButtons = new ArrayList<>();
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable fadeMenu = () -> fadeIdleMenu();
    private TextView handle;
    private View picker;
    private WindowManager.LayoutParams handleParams;
    private WindowManager.LayoutParams pickerParams;
    private long handleDownTime = -1;
    private long outsideDownTime = -1;
    private Float dockDraft;
    private boolean editing;
    private boolean playing;
    private int playingId;
    private boolean started;

    static boolean running() { return current != null; }

    static void setEditorOpen(boolean open) {
        editorOpen = open;
        if (current == null || !current.started) return;
        if (open) {
            current.stopPlayback();
            current.hideWindows();
        } else {
            current.showWindows();
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        current = this;
        settings = new VoiceSettings(this);
        library = new VoiceLibrary(this);
        player = new ClipPlayer(this);
        displays = getSystemService(DisplayManager.class);
        Display display = displays.getDisplay(Display.DEFAULT_DISPLAY);
        if (display != null) {
            overlayContext = createDisplayContext(display);
            if (Build.VERSION.SDK_INT >= 30) overlayContext = overlayContext.createWindowContext(
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
        } else {
            overlayContext = this;
        }
        windows = overlayContext.getSystemService(WindowManager.class);
        displays.registerDisplayListener(this, uiHandler);
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "悬浮窗", NotificationManager.IMPORTANCE_LOW));
    }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        if (intent != null && STOP.equals(intent.getAction())) {
            settings.saveOverlayEnabled(false);
            stopSelf();
            return START_NOT_STICKY;
        }
        updateForeground();
        if (!settings.overlayEnabled() || !Settings.canDrawOverlays(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        started = true;
        if (!editorOpen) showWindows();
        return START_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        started = false;
        displays.unregisterDisplayListener(this);
        player.stop();
        hideWindows();
        stopForeground(STOP_FOREGROUND_REMOVE);
        if (current == this) current = null;
        super.onDestroy();
    }

    private void updateForeground() {
        int options = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open = PendingIntent.getActivity(this, 1, new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP), options);
        PendingIntent stop = PendingIntent.getService(this, 2,
                new Intent(this, OverlayService.class).setAction(STOP), options);
        Notification notification = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("语音盒悬浮窗已开启")
                .setContentText("点此返回设置，也可直接关闭悬浮窗")
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "关闭悬浮窗", stop).build())
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
            if (playing) type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK;
            startForeground(NOTIFICATION, notification, type);
        } else {
            startForeground(NOTIFICATION, notification);
        }
    }

    private void showWindows() {
        if (handle != null) return;
        if (!Settings.canDrawOverlays(this)) {
            stopSelf();
            return;
        }
        library.reloadImported(this);
        for (VoiceSettings.Button button : settings.buttons()) quickButtons.add(new QuickButton(button));
        handle = DockEdge.createHandle(overlayContext, event -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) handleDownTime = event.getDownTime();
            else if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) handleDownTime = -1;
            resetMenuFade();
        });
        handleParams = params(1, 1);
        if (Build.VERSION.SDK_INT >= 30) {
            handleParams.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        }
        handle.setOnClickListener(v -> {
            boolean alreadyClosed = handleTouchClosedPicker();
            handleDownTime = -1;
            if (alreadyClosed) return;
            if (editing) {
                editing = false;
                refreshWindows();
                resetMenuFade();
            } else if (picker == null) {
                openPicker();
            } else {
                closePicker();
            }
        });
        Ui.draggable(handle, new Ui.DragTarget() {
            private boolean swipeIn;
            private boolean inLandscape;
            private DockEdge edge;
            private Rect start;
            @Override public boolean enabled() { return picker == null && !handleTouchClosedPicker(); }
            @Override public void begin() {
                swipeIn = false;
                inLandscape = landscape();
                edge = settings.edge(inLandscape);
                start = edge.frame(overlayContext, dockBounds(), settings.dockPosition(inLandscape), cutoutAreas());
            }
            @Override public void move(float dx, float dy) {
                if (inLandscape != landscape()) return;
                if (editing) {
                    dockDraft = edge.draggedPosition(dockBounds(), start, dx, dy);
                    positionWindows();
                } else {
                    swipeIn = edge.openedBySwipe(dx, dy, Ui.dp(overlayContext, 14));
                }
            }
            @Override public void finish(boolean cancelled) {
                if (editing) {
                    if (!cancelled && dockDraft != null && inLandscape == landscape()) {
                        settings.saveDockPosition(inLandscape, dockDraft);
                    }
                    dockDraft = null;
                    positionWindows();
                } else if (!cancelled && swipeIn && inLandscape == landscape() && !handleTouchClosedPicker()) {
                    openPicker();
                }
                handleDownTime = -1;
            }
        });
        if (Build.VERSION.SDK_INT >= 29) handle.addOnLayoutChangeListener((view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> view.setSystemGestureExclusionRects(
                Collections.singletonList(new Rect(0, 0, right - left, bottom - top))));

        refreshWindows();
        if (handle == null) return;
        try {
            for (QuickButton button : quickButtons) windows.addView(button.view, button.layout);
            windows.addView(handle, handleParams);
            resetMenuFade();
        } catch (RuntimeException error) {
            failOverlay(error);
        }
    }

    private final class QuickButton {
        final VoiceSettings.Button settingsButton;
        final TextView view;
        final WindowManager.LayoutParams layout;
        PointF draft;

        QuickButton(VoiceSettings.Button button) {
            settingsButton = button;
            view = Ui.floatButton(overlayContext);
            layout = params(1, 1);
            view.setOnClickListener(v -> {
                if (editing) return;
                if (playing && playingId == button.id) {
                    stopPlayback();
                } else {
                    settings.select(button);
                    playClip(button.id, library.selected(button.selected()), button.volume());
                }
            });
            Ui.draggable(view, new Ui.DragTarget() {
                private int startX;
                private int startY;
                private boolean inLandscape;
                @Override public boolean enabled() { return editing; }
                @Override public void begin() {
                    startX = layout.x;
                    startY = layout.y;
                    inLandscape = landscape();
                }
                @Override public void move(float dx, float dy) {
                    if (!editing || inLandscape != landscape()) return;
                    draft = Ui.fractions(buttonBounds(bounds()), layout.width, layout.height, startX + dx, startY + dy);
                    positionWindows();
                }
                @Override public void finish(boolean cancelled) {
                    if (!cancelled && editing && draft != null && inLandscape == landscape()) {
                        button.savePosition(inLandscape, draft);
                    }
                    draft = null;
                    positionWindows();
                }
            });
        }
    }

    private void openPicker() {
        if (picker != null || editing) return;
        LinearLayout panel = new LinearLayout(overlayContext) {
            @Override public boolean dispatchTouchEvent(MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_OUTSIDE && picker == this) {
                    outsideDownTime = event.getDownTime();
                    closePicker();
                    return true;
                }
                return super.dispatchTouchEvent(event);
            }
        };
        panel.setOrientation(LinearLayout.VERTICAL);
        Ui.padding(panel, 10, 6, 10, 9);
        panel.setBackground(Ui.background(overlayContext, 0xffedf6f2, 16, Ui.LINE));
        LinearLayout heading = Ui.row(overlayContext);
        TextView title = Ui.text(overlayContext, "绑定语音", 15, Ui.INK, true);
        heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        TextView close = Ui.button(overlayContext, "收起", false);
        heading.addView(close);
        close.setOnClickListener(v -> closePicker());
        panel.addView(heading, -1, -2);
        new PickerBinding(panel);
        LinearLayout actions = Ui.row(overlayContext);
        TextView stop = Ui.button(overlayContext, "停止播放", false);
        actions.addView(stop, new LinearLayout.LayoutParams(0, -2, 1));
        stop.setOnClickListener(v -> stopPlayback());
        TextView edit = Ui.button(overlayContext, "移动按钮和入口", true);
        LinearLayout.LayoutParams editParams = new LinearLayout.LayoutParams(0, -2, 1);
        editParams.leftMargin = Ui.dp(overlayContext, 6);
        actions.addView(edit, editParams);
        edit.setOnClickListener(v -> {
            closePicker();
            if (handle == null) return;
            editing = true;
            refreshWindows();
            resetMenuFade();
            Toast.makeText(this, "拖动播放按钮或沿边拖动入口，点 ✓ 锁定", Toast.LENGTH_SHORT).show();
        });
        panel.addView(actions, -1, -2);
        picker = panel;
        pickerParams = params(1, 1);
        pickerParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
        refreshWindows();
        if (picker != panel) return;
        try {
            windows.addView(panel, pickerParams);
            resetMenuFade();
        } catch (RuntimeException error) {
            failOverlay(error);
        }
    }

    private final class PickerBinding implements VoicePicker.Actions {
        private final List<VoiceSettings.Button> buttons = settings.buttons();
        private final FrameLayout tabs = new FrameLayout(overlayContext);
        private final VoicePicker list;
        private VoiceSettings.Button target = buttons.get(0);

        PickerBinding(LinearLayout panel) {
            for (VoiceSettings.Button button : buttons) {
                if (button.id == settings.activeId()) target = button;
            }
            if (buttons.size() > 1) panel.addView(tabs, -1, Ui.dp(overlayContext, 40));
            boolean wide = landscape() && bounds().width() >= Ui.dp(overlayContext, 540);
            list = new VoicePicker(overlayContext, library, target.selected(), false, wide, this);
            panel.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
            refreshTabs();
        }

        @Override public void select(VoiceLibrary.Clip clip) {
            target.saveClip(clip);
            list.setSelectedPath(target.selected());
            refreshTabs();
            refreshWindows();
        }

        @Override public void play(VoiceLibrary.Clip clip) { playClip(0, clip, target.volume()); }

        private void refreshTabs() {
            if (buttons.size() < 2) return;
            tabs.removeAllViews();
            tabs.addView(Ui.buttonTabs(overlayContext, buttons, library, target.id, button -> {
                settings.select(button);
                target = button;
                list.setSelectedPath(button.selected());
                refreshTabs();
            }), -1, -1);
        }
    }

    private void closePicker() {
        remove(picker);
        picker = null;
        pickerParams = null;
        refreshWindows();
        resetMenuFade();
    }

    private void hideWindows() {
        uiHandler.removeCallbacks(fadeMenu);
        if (handle != null) handle.animate().cancel();
        remove(picker);
        remove(handle);
        for (QuickButton button : quickButtons) remove(button.view);
        quickButtons.clear();
        picker = null;
        pickerParams = null;
        handle = null;
        handleDownTime = -1;
        outsideDownTime = -1;
        dockDraft = null;
        editing = false;
    }

    private void resetMenuFade() {
        uiHandler.removeCallbacks(fadeMenu);
        if (handle == null) return;
        handle.animate().cancel();
        handle.setAlpha(1);
        if (!editing && picker == null) uiHandler.postDelayed(fadeMenu, MENU_IDLE_MS);
    }

    private void fadeIdleMenu() {
        if (editing || handle == null || picker != null) return;
        handle.animate().alpha(MENU_IDLE_OPACITY).setDuration(180).start();
    }

    private boolean handleTouchClosedPicker() {
        return handleDownTime != -1 && handleDownTime == outsideDownTime;
    }

    private void remove(View view) {
        if (view == null || view.getParent() == null) return;
        try {
            windows.removeViewImmediate(view);
        } catch (IllegalArgumentException error) {
            Log.w("VoiceBox", "Overlay already removed", error);
        }
    }

    private void playClip(int id, VoiceLibrary.Clip clip, int volume) {
        playing = true;
        playingId = id;
        updateForeground();
        refreshWindows();
        player.play(clip, settings.speaker(), volume, () -> {
            playing = false;
            playingId = 0;
            updateForeground();
            refreshWindows();
        });
    }

    private void stopPlayback() {
        if (!playing) return;
        player.stop();
        playing = false;
        playingId = 0;
        updateForeground();
        refreshWindows();
    }

    private void refreshWindows() {
        if (handle == null) return;
        boolean landscape = landscape();
        for (QuickButton button : quickButtons) {
            Ui.updateFloatButton(button.view, button.settingsButton, library,
                    playing && button.settingsButton.id == playingId, editing);
            if (editing) button.view.setAlpha(1);
            boolean visible = button.settingsButton.visibleIn(landscape);
            int visibility = visible ? View.VISIBLE : View.INVISIBLE;
            if (button.view.getVisibility() != visibility) {
                button.view.setVisibility(visibility);
                button.layout.alpha = visible ? 1 : 0;
                if (visible) button.layout.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                else button.layout.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                if (button.view.getParent() != null) {
                    try {
                        windows.updateViewLayout(button.view, button.layout);
                    } catch (RuntimeException error) {
                        failOverlay(error);
                        return;
                    }
                }
            }
        }
        positionWindows();
    }

    @SuppressWarnings("deprecation")
    private WindowManager.LayoutParams params(int width, int height) {
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(width, height,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        if (Build.VERSION.SDK_INT >= 30) params.setFitInsetsTypes(0);
        if (Build.VERSION.SDK_INT >= 28) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        return params;
    }

    @SuppressWarnings("deprecation")
    private Rect bounds() {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowMetrics metrics = windows.getCurrentWindowMetrics();
            Insets cutout = metrics.getWindowInsets().getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout());
            Insets bars = metrics.getWindowInsets().getInsets(WindowInsets.Type.systemBars());
            Rect display = metrics.getBounds();
            return new Rect(Math.max(cutout.left, bars.left), Math.max(cutout.top, bars.top),
                    display.width() - Math.max(cutout.right, bars.right),
                    display.height() - Math.max(cutout.bottom, bars.bottom));
        }
        Point screen = new Point();
        windows.getDefaultDisplay().getRealSize(screen);
        if (Build.VERSION.SDK_INT >= 29) {
            android.view.DisplayCutout cutout = windows.getDefaultDisplay().getCutout();
            if (cutout != null) return new Rect(cutout.getSafeInsetLeft(), cutout.getSafeInsetTop(),
                    screen.x - cutout.getSafeInsetRight(), screen.y - cutout.getSafeInsetBottom());
        }
        return new Rect(0, 0, screen.x, screen.y);
    }

    private Rect buttonBounds(Rect screen) {
        Rect safe = new Rect(screen);
        safe.inset(Ui.dp(overlayContext, 8), Ui.dp(overlayContext, 8));
        return safe;
    }

    @SuppressWarnings("deprecation")
    private Rect dockBounds() {
        if (Build.VERSION.SDK_INT >= 30) {
            Rect display = windows.getCurrentWindowMetrics().getBounds();
            return new Rect(0, 0, display.width(), display.height());
        }
        Point screen = new Point();
        windows.getDefaultDisplay().getRealSize(screen);
        return new Rect(0, 0, screen.x, screen.y);
    }

    @SuppressWarnings("deprecation")
    private List<Rect> cutoutAreas() {
        DisplayCutout cutout = null;
        if (Build.VERSION.SDK_INT >= 30) {
            cutout = windows.getCurrentWindowMetrics().getWindowInsets().getDisplayCutout();
        } else if (Build.VERSION.SDK_INT >= 29) {
            cutout = windows.getDefaultDisplay().getCutout();
        }
        return cutout == null ? Collections.emptyList() : cutout.getBoundingRects();
    }

    private boolean landscape() {
        Rect display = dockBounds();
        return display.width() > display.height();
    }

    private void positionWindows() {
        if (handle == null) return;
        Rect screen = bounds();
        Rect safe = buttonBounds(screen);
        boolean landscape = landscape();
        DockEdge edge = settings.edge(landscape);
        edge.style(handle, picker != null, editing);
        Rect handleFrame = edge.frame(overlayContext, dockBounds(),
                dockDraft == null ? settings.dockPosition(landscape) : dockDraft, cutoutAreas());
        try {
            for (QuickButton button : quickButtons) {
                PointF position = button.draft == null ? button.settingsButton.position(landscape) : button.draft;
                int width = Ui.floatWidth(overlayContext, button.settingsButton);
                int height = Ui.floatHeight(overlayContext, button.settingsButton);
                int x = Ui.atFraction(safe.left, safe.width() - width, position.x);
                int y = Ui.atFraction(safe.top, safe.height() - height, position.y);
                place(button.view, button.layout, x, y, width, height);
            }
            place(handle, handleParams, handleFrame.left, handleFrame.top, handleFrame.width(), handleFrame.height());
            if (picker != null) {
                Rect frame = edge.pickerFrame(overlayContext, screen, handleFrame, landscape);
                place(picker, pickerParams, frame.left, frame.top, frame.width(), frame.height());
            }
        } catch (RuntimeException error) {
            failOverlay(error);
        }
    }

    private void place(View view, WindowManager.LayoutParams params, int x, int y, int width, int height) {
        if (params.x == x && params.y == y && params.width == width && params.height == height) return;
        params.x = x;
        params.y = y;
        params.width = width;
        params.height = height;
        if (view.getParent() != null) windows.updateViewLayout(view, params);
    }

    private void failOverlay(RuntimeException error) {
        Log.w("VoiceBox", "Unable to show overlay", error);
        hideWindows();
        Toast.makeText(this, "悬浮窗无法显示，请检查系统权限", Toast.LENGTH_SHORT).show();
        stopSelf();
    }

    @Override public void onDisplayAdded(int id) {}
    @Override public void onDisplayRemoved(int id) {}
    @Override public void onDisplayChanged(int id) {
        if (id == Display.DEFAULT_DISPLAY) refreshWindows();
    }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        dockDraft = null;
        for (QuickButton button : quickButtons) button.draft = null;
        editing = false;
        if (picker != null) closePicker();
        else {
            refreshWindows();
            resetMenuFade();
        }
    }
}
