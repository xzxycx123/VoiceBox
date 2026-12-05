package app.voicebox;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

final class ImportedAudio {
    static final String CATEGORY = "我的音频";
    private static final String AUDIO = "audio";
    private static final String TITLE = "title.txt";

    private static File folder(Context context) {
        return new File(context.getFilesDir(), "imported_audio");
    }

    static List<VoiceLibrary.Clip> list(Context context) {
        List<VoiceLibrary.Clip> result = new ArrayList<>();
        File[] entries = folder(context).listFiles();
        if (entries == null) return result;
        for (File entry : entries) {
            String id = entry.getName();
            File audio = new File(entry, AUDIO);
            if (!entry.isDirectory() || id.startsWith(".") || !audio.isFile()) continue;
            try {
                String title = new String(Files.readAllBytes(new File(entry, TITLE).toPath()), StandardCharsets.UTF_8);
                result.add(new VoiceLibrary.Clip(CATEGORY, title, "imported/" + id, audio));
            } catch (IOException error) {
                Log.w("VoiceBox", "Could not read imported audio title", error);
            }
        }
        result.sort(Comparator.comparing(VoiceLibrary.Clip::title, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(VoiceLibrary.Clip::path));
        return result;
    }

    static boolean importFile(Context context, Uri source) {
        File root = folder(context);
        String id = UUID.randomUUID().toString();
        File staging = new File(context.getCacheDir(), "audio-" + id);
        File audio = new File(staging, AUDIO);
        File metadata = new File(staging, TITLE);
        try {
            if ((!root.isDirectory() && !root.mkdirs()) || !staging.mkdir()) {
                throw new IOException("Unable to create audio directory");
            }
            ContentResolver resolver = context.getContentResolver();
            String title = title(resolver, source);
            try (InputStream input = resolver.openInputStream(source); FileOutputStream output = new FileOutputStream(audio)) {
                if (input == null) throw new IOException("Audio file is unavailable");
                byte[] buffer = new byte[32 * 1024];
                int read;
                while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
            }
            checkAudio(audio);
            Files.write(metadata.toPath(), title.getBytes(StandardCharsets.UTF_8));
            if (!staging.renameTo(new File(root, id))) throw new IOException("Unable to publish audio");
            return true;
        } catch (IOException | RuntimeException error) {
            Log.w("VoiceBox", "Unable to import audio", error);
            return false;
        } finally {
            metadata.delete();
            audio.delete();
            staging.delete();
        }
    }

    private static String title(ContentResolver resolver, Uri source) {
        try (Cursor cursor = resolver.query(source, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String raw = cursor.getString(0);
                String value = raw == null ? "" : raw.trim();
                int extension = value.lastIndexOf('.');
                String title = (extension > 0 ? value.substring(0, extension) : value).trim();
                if (!title.isEmpty()) return title;
            }
        } catch (RuntimeException error) {
            Log.w("VoiceBox", "Unable to query audio name", error);
        }
        return "导入的音频";
    }

    private static void checkAudio(File audio) throws IOException {
        MediaExtractor extractor = new MediaExtractor();
        try (FileInputStream input = new FileInputStream(audio)) {
            extractor.setDataSource(input.getFD());
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                String mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) return;
            }
            throw new IOException("File has no supported audio track");
        } finally {
            extractor.release();
        }
    }

    private ImportedAudio() {}
}
