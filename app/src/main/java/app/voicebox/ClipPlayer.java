package app.voicebox;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Build;
import android.util.Log;
import android.widget.Toast;

import java.io.FileInputStream;
import java.io.IOException;

final class ClipPlayer {
    private final Context context;
    private MediaPlayer player;
    private float volume;
    private boolean prepared;

    ClipPlayer(Context context) {
        this.context = context;
    }

    void play(VoiceLibrary.Clip clip, boolean preferSpeaker, int volumePercent, Runnable finished) {
        stop();
        setVolume(volumePercent);
        if (clip == null) {
            Toast.makeText(context, "没有可播放的语音", Toast.LENGTH_SHORT).show();
            finished.run();
            return;
        }

        MediaPlayer next = new MediaPlayer();
        player = next;
        try {
            next.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            setSource(next, clip);
            next.setOnPreparedListener(ready -> {
                if (player != ready) return;
                try {
                    if (preferSpeaker) preferSpeaker(ready);
                    ready.setVolume(volume, volume);
                    ready.start();
                    prepared = true;
                } catch (RuntimeException error) {
                    Log.w("VoiceBox", "Unable to start " + clip.path(), error);
                    fail(ready, finished);
                }
            });
            next.setOnCompletionListener(done -> {
                if (player != done) return;
                stop();
                finished.run();
            });
            next.setOnErrorListener((failed, what, extra) -> {
                Log.w("VoiceBox", "Playback error " + what + "/" + extra + " for " + clip.path());
                fail(failed, finished);
                return true;
            });
            next.prepareAsync();
        } catch (IOException | RuntimeException error) {
            Log.w("VoiceBox", "Unable to open " + clip.path(), error);
            fail(next, finished);
        }
    }

    void setVolume(int percent) {
        volume = percent / 100f;
        if (prepared && player != null) player.setVolume(volume, volume);
    }

    private void setSource(MediaPlayer media, VoiceLibrary.Clip clip) throws IOException {
        if (clip.localFile() != null) {
            try (FileInputStream audio = new FileInputStream(clip.localFile())) {
                media.setDataSource(audio.getFD());
            }
        } else {
            try (AssetFileDescriptor asset = context.getAssets().openFd(clip.path())) {
                media.setDataSource(asset.getFileDescriptor(), asset.getStartOffset(), asset.getLength());
            }
        }
    }

    private void preferSpeaker(MediaPlayer media) {
        if (Build.VERSION.SDK_INT < 28) return;
        AudioManager audio = context.getSystemService(AudioManager.class);
        for (AudioDeviceInfo output : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            if (output.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
                media.setPreferredDevice(output);
                return;
            }
        }
    }

    private void fail(MediaPlayer failed, Runnable finished) {
        if (player != failed) return;
        stop();
        Toast.makeText(context, "播放失败", Toast.LENGTH_SHORT).show();
        finished.run();
    }

    void stop() {
        MediaPlayer current = player;
        player = null;
        prepared = false;
        if (current != null) current.release();
    }
}
