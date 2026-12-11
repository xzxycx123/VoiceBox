package app.voicebox;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Rect;
import android.view.Gravity;
import android.view.MotionEvent;
import android.widget.TextView;

import java.util.List;
import java.util.function.Consumer;

enum DockEdge {
    LEFT("左侧", "›", "‹"),
    TOP("上方", "⌄", "⌃"),
    RIGHT("右侧", "‹", "›"),
    BOTTOM("下方", "⌃", "⌄");

    final String label;
    private final String inward;
    private final String outward;

    DockEdge(String label, String inward, String outward) {
        this.label = label;
        this.inward = inward;
        this.outward = outward;
    }

    boolean horizontal() { return this == TOP || this == BOTTOM; }

    static TextView createHandle(Context context, Consumer<MotionEvent> onTouch) {
        TextView handle = new TextView(context) {
            @Override public boolean dispatchTouchEvent(MotionEvent event) {
                if (onTouch != null) onTouch.accept(event);
                return super.dispatchTouchEvent(event);
            }
        };
        handle.setGravity(Gravity.CENTER);
        handle.setIncludeFontPadding(false);
        handle.setFocusable(true);
        return handle;
    }

    Rect frame(Context context, Rect bounds, float fraction, List<Rect> cutouts) {
        int width = Math.min(bounds.width(), Ui.dp(context, horizontal() ? 56 : 18));
        int height = Math.min(bounds.height(), Ui.dp(context, horizontal() ? 18 : 56));
        int x = horizontal() ? Ui.atFraction(bounds.left, bounds.width() - width, fraction)
                : this == LEFT ? bounds.left : bounds.right - width;
        int y = horizontal() ? this == TOP ? bounds.top : bounds.bottom - height
                : Ui.atFraction(bounds.top, bounds.height() - height, fraction);
        Rect ideal = new Rect(x, y, x + width, y + height);
        if (clear(ideal, cutouts)) return ideal;
        boolean alongX = horizontal();
        int start = alongX ? x : y;
        int min = alongX ? bounds.left : bounds.top;
        int max = alongX ? bounds.right - width : bounds.bottom - height;
        Rect best = ideal;
        int distance = Integer.MAX_VALUE;
        for (Rect cutout : cutouts) {
            int before = alongX ? cutout.left - width : cutout.top - height;
            int after = alongX ? cutout.right : cutout.bottom;
            for (int adjacent : new int[] {before, after}) {
                if (adjacent < min || adjacent > max || Math.abs(start - adjacent) >= distance) continue;
                Rect candidate = new Rect(ideal);
                candidate.offsetTo(alongX ? adjacent : x, alongX ? y : adjacent);
                if (clear(candidate, cutouts)) {
                    best = candidate;
                    distance = Math.abs(start - adjacent);
                }
            }
        }
        return best;
    }

    private boolean clear(Rect frame, List<Rect> cutouts) {
        for (Rect cutout : cutouts) {
            if (Rect.intersects(frame, cutout)) return false;
        }
        return true;
    }

    float draggedPosition(Rect bounds, Rect start, float dx, float dy) {
        return horizontal() ? Ui.fraction(start.left + dx - bounds.left, bounds.width() - start.width())
                : Ui.fraction(start.top + dy - bounds.top, bounds.height() - start.height());
    }

    boolean openedBySwipe(float dx, float dy, int threshold) {
        float depth = switch (this) {
            case LEFT -> dx;
            case TOP -> dy;
            case RIGHT -> -dx;
            case BOTTOM -> -dy;
        };
        return depth > threshold && Math.abs(horizontal() ? dx : dy) < depth;
    }

    Rect pickerFrame(Context context, Rect bounds, Rect handle, boolean landscape) {
        int space = Ui.dp(context, 5);
        int width = Math.min(bounds.width() - (horizontal() ? 0 : handle.width() + space),
                Ui.dp(context, landscape ? 450 : 320));
        int height = Math.min(bounds.height() - (horizontal() ? handle.height() + space : 0), Ui.dp(context, 368));
        width = Math.max(1, width);
        height = Math.max(1, height);
        int x = switch (this) {
            case LEFT -> clamp(handle.right + space, bounds.left, bounds.right - width);
            case RIGHT -> clamp(handle.left - space - width, bounds.left, bounds.right - width);
            default -> clamp(handle.centerX() - width / 2, bounds.left, bounds.right - width);
        };
        int y = switch (this) {
            case TOP -> clamp(handle.bottom + space, bounds.top, bounds.bottom - height);
            case BOTTOM -> clamp(handle.top - space - height, bounds.top, bounds.bottom - height);
            default -> clamp(handle.centerY() - height / 2, bounds.top, bounds.bottom - height);
        };
        return new Rect(x, y, x + width, y + height);
    }

    private int clamp(int point, int low, int high) { return Math.max(low, Math.min(point, high)); }

    void style(TextView handle, boolean open, boolean editing) {
        String symbol = editing ? "✓" : open ? outward : inward;
        float size = horizontal() || editing ? 15 : 20;
        if (!symbol.contentEquals(handle.getText())) {
            handle.setText(symbol);
            Ui.buttonStyle(handle, editing ? 0xff125fbd : Ui.GREEN, Color.WHITE, 8);
        }
        handle.setTextSize(size);
        handle.setContentDescription(editing ? "完成布局编辑，可沿屏幕边缘拖动" :
                open ? "收起语音选择" : "展开语音选择");
    }
}
