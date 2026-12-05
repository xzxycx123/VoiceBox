package app.voicebox;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class VoiceLibrary {
    static final class Clip {
        private final String category;
        private final String title;
        private final String path;
        private final File localFile;

        Clip(String category, String title, String path) {
            this(category, title, path, null);
        }

        Clip(String category, String title, String path, File localFile) {
            this.category = category;
            this.title = title;
            this.path = path;
            this.localFile = localFile;
        }

        String category() { return category; }
        String title() { return title; }
        String path() { return path; }
        File localFile() { return localFile; }
    }

    final List<String> categories = new ArrayList<>();
    private final List<Clip> clips = new ArrayList<>();
    private Clip defaultClip;

    VoiceLibrary(Context context) {
        try (BufferedReader catalog = new BufferedReader(new InputStreamReader(
                context.getAssets().open("voices.tsv"), StandardCharsets.UTF_8))) {
            String row;
            while ((row = catalog.readLine()) != null) {
                String[] fields = row.split("\t", -1);
                if (fields.length != 3) continue;
                Clip clip = new Clip(fields[0], fields[1], fields[2]);
                clips.add(clip);
                if (!categories.contains(clip.category())) categories.add(clip.category());
                if (clip.title().equals("准备啊")) defaultClip = clip;
            }
        } catch (IOException error) {
            Log.w("VoiceBox", "Unable to read bundled audio", error);
        }
        reloadImported(context);
    }

    void reloadImported(Context context) {
        clips.removeIf(clip -> clip.localFile() != null);
        categories.remove(ImportedAudio.CATEGORY);
        List<Clip> imported = ImportedAudio.list(context);
        if (!imported.isEmpty()) {
            categories.add(0, ImportedAudio.CATEGORY);
            clips.addAll(imported);
        }
    }

    Clip selected(String path) {
        for (Clip clip : clips) {
            if (clip.path().equals(path)) return clip;
        }
        if (defaultClip != null) return defaultClip;
        return clips.isEmpty() ? null : clips.get(0);
    }

    List<Clip> filter(String category, String query) {
        String term = query.trim().toLowerCase(Locale.ROOT);
        List<Clip> result = new ArrayList<>();
        for (Clip clip : clips) {
            if (category != null && !category.equals(clip.category())) continue;
            if (clip.title().toLowerCase(Locale.ROOT).contains(term)) result.add(clip);
        }
        return result;
    }
}
