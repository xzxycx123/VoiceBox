package app.voicebox;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.PointF;

import java.util.ArrayList;
import java.util.List;

final class VoiceSettings {
    static final String DEFAULT_LABEL = "播放";
    static final int MIN_BUTTON_SIZE = 24;
    static final int MAX_BUTTON_SIZE = 104;
    static final int MAX_BUTTON_TRANSPARENCY = 90;
    static final int DEFAULT_BUTTON_COLOR = 0xff087a66;
    final SharedPreferences values;

    VoiceSettings(Context context) {
        values = context.getSharedPreferences("voicebox", Context.MODE_PRIVATE);
    }

    boolean portraitEditor() { return values.getBoolean("portrait", false); }
    boolean speaker() { return values.getBoolean("speaker", false); }
    boolean overlayEnabled() { return values.getBoolean("overlayEnabled", false); }

    void saveOverlayEnabled(boolean enabled) {
        values.edit().putBoolean("overlayEnabled", enabled).apply();
    }

    List<Button> buttons() {
        List<Button> result = new ArrayList<>();
        for (String id : values.getString("buttons", "1").split(",")) {
            result.add(new Button(values, Integer.parseInt(id)));
        }
        return result;
    }

    int activeId() { return values.getInt("activeButton", 1); }

    void select(Button button) { values.edit().putInt("activeButton", button.id).apply(); }

    Button addButton() {
        int id = values.getInt("nextButton", 2);
        String ids = values.getString("buttons", "1");
        values.edit().putString("buttons", ids + "," + id)
                .putInt("nextButton", id + 1).putInt("activeButton", id).apply();
        return new Button(values, id);
    }

    void deleteButton(Button button) {
        List<Button> remaining = buttons();
        if (remaining.size() <= 1 || !remaining.removeIf(item -> item.id == button.id)) return;
        StringBuilder ids = new StringBuilder();
        for (Button item : remaining) {
            if (ids.length() > 0) ids.append(',');
            ids.append(item.id);
        }
        SharedPreferences.Editor edit = values.edit().putString("buttons", ids.toString());
        if (activeId() == button.id) edit.putInt("activeButton", remaining.get(0).id);
        for (String field : new String[] {"size", "opacity", "oval", "label", "selected", "color", "hidePortrait", "volume",
                "landscape_x", "landscape_y", "portrait_x", "portrait_y"}) {
            edit.remove(button.key(field));
        }
        edit.apply();
    }

    DockEdge edge(boolean landscape) {
        return DockEdge.valueOf(values.getString(dockKey(landscape, "edge"), DockEdge.LEFT.name()));
    }

    void saveEdge(boolean landscape, DockEdge edge) {
        values.edit().putString(dockKey(landscape, "edge"), edge.name()).apply();
    }

    float dockPosition(boolean landscape) {
        return values.getFloat(dockKey(landscape, "position"), .62f);
    }

    void saveDockPosition(boolean landscape, float position) {
        values.edit().putFloat(dockKey(landscape, "position"), position).apply();
    }

    private String dockKey(boolean landscape, String field) {
        return (landscape ? "dock_landscape_" : "dock_portrait_") + field;
    }

    static final class Button {
        final int id;
        private final SharedPreferences values;

        Button(SharedPreferences values, int id) {
            this.values = values;
            this.id = id;
        }

        // The first slot uses the original keys so upgrades retain the old button.
        private String key(String field) { return id == 1 ? field : "button_" + id + "_" + field; }

        int size() { return values.getInt(key("size"), 60); }
        int opacity() { return values.getInt(key("opacity"), 88); }
        int volume() { return values.getInt(key("volume"), 100); }
        boolean oval() { return values.getBoolean(key("oval"), true); }
        boolean hidePortrait() { return values.getBoolean(key("hidePortrait"), false); }
        boolean visibleIn(boolean landscape) { return landscape || !hidePortrait(); }
        int color() { return values.getInt(key("color"), DEFAULT_BUTTON_COLOR); }
        String customLabel() { return values.getString(key("label"), ""); }
        String selected() { return values.getString(key("selected"), ""); }

        String label(VoiceLibrary library) {
            String custom = customLabel();
            if (!custom.isEmpty()) return custom;
            VoiceLibrary.Clip clip = library.selected(selected());
            return clip == null ? DEFAULT_LABEL : clip.title();
        }

        void saveSize(int size) { values.edit().putInt(key("size"), size).apply(); }
        void saveOpacity(int opacity) { values.edit().putInt(key("opacity"), opacity).apply(); }
        void saveVolume(int volume) { values.edit().putInt(key("volume"), volume).apply(); }
        void saveOval(boolean oval) { values.edit().putBoolean(key("oval"), oval).apply(); }
        void saveColor(int color) { values.edit().putInt(key("color"), color).apply(); }
        void saveHidePortrait(boolean hide) { values.edit().putBoolean(key("hidePortrait"), hide).apply(); }
        void saveLabel(String label) { values.edit().putString(key("label"), label).apply(); }
        void saveClip(VoiceLibrary.Clip clip) { values.edit().putString(key("selected"), clip.path()).apply(); }

        PointF position(boolean landscape) {
            String orientation = landscape ? "landscape" : "portrait";
            int index = id - 1;
            float x = .91f - (index / 5 % 5) * (landscape ? .15f : .19f);
            float[] slots = landscape ? new float[] {.49f, .78f, .23f, .98f, .02f}
                    : new float[] {.78f, .63f, .93f, .48f, .33f};
            return new PointF(values.getFloat(key(orientation + "_x"), x),
                    values.getFloat(key(orientation + "_y"), slots[index % slots.length]));
        }

        void savePosition(boolean landscape, PointF point) {
            String orientation = landscape ? "landscape" : "portrait";
            values.edit().putFloat(key(orientation + "_x"), point.x)
                    .putFloat(key(orientation + "_y"), point.y).apply();
        }

        void resetPosition(boolean landscape) {
            String orientation = landscape ? "landscape" : "portrait";
            values.edit().remove(key(orientation + "_x")).remove(key(orientation + "_y")).apply();
        }
    }
}
