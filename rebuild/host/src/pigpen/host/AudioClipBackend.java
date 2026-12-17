package pigpen.host;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import javax.sound.sampled.FloatControl;
import wildtangent.webdriver.WTAudioClip;
import wildtangent.webdriver.WTObject;
import wildtangent.webdriver.WTOnLoadEvent;

/**
 * Java Sound implementation of the original WTAudioClip interface.
 *
 * <p>The game restarts a sound whenever it is triggered (a pellet eaten, a
 * death), and the native driver mixed overlapping one-shots. A single
 * {@link Clip} would cut the previous instance off, which made rapid eating
 * sound clipped, so each clip owns a small voice pool and a trigger picks a
 * free voice.
 */
final class AudioClipBackend implements WTAudioClip {
    private static final int VOICES = 4;
    private static final java.util.List<AudioClipBackend> OPEN = new java.util.ArrayList<>();

    private final Clip[] voices;
    private final String name;
    private int volume = 100;
    private int pan;
    private int frequency = 100;
    private int next;

    private AudioClipBackend(Clip[] voices, String name) {
        this.voices = voices;
        this.name = name;
        applyVolume();
        OPEN.add(this);
    }

    /** Stops and closes every clip the game loaded (called on host dispose). */
    static void closeAll() {
        for (AudioClipBackend clip : OPEN) clip.close();
        OPEN.clear();
    }

    void close() {
        stop();
        for (Clip voice : voices) {
            try {
                voice.close();
            } catch (Exception ignored) {
            }
        }
    }

    static WTAudioClip load(Assets assets, String logicalName) {
        Path path = assets.resolve(logicalName);
        if (!Files.isRegularFile(path)) {
            Path wav = Path.of(path.toString().replaceFirst("\\.pcm\\.wav$", ".wav"));
            if (Files.isRegularFile(wav)) path = wav;
        }
        if (!Files.isRegularFile(path)) return null;
        try {
            byte[] data = Files.readAllBytes(path);
            Clip[] voices = new Clip[VOICES];
            for (int i = 0; i < VOICES; i++) {
                AudioInputStream in = AudioSystem.getAudioInputStream(new ByteArrayInputStream(data));
                Clip clip = AudioSystem.getClip();
                clip.open(in);
                in.close();
                voices[i] = clip;
            }
            return new AudioClipBackend(voices, logicalName);
        } catch (Exception e) {
            System.out.println("audio unavailable: " + logicalName + " (" + e.getMessage() + ")");
            return null;
        }
    }

    private Clip freeVoice() {
        for (int i = 0; i < voices.length; i++) {
            int index = (next + i) % voices.length;
            if (!voices[index].isRunning()) {
                next = (index + 1) % voices.length;
                return voices[index];
            }
        }
        // All busy: steal the oldest voice so a new trigger is still heard.
        Clip clip = voices[next];
        next = (next + 1) % voices.length;
        clip.stop();
        return clip;
    }

    private void applyVolume(Clip clip) {
        try {
            FloatControl gain = (FloatControl) clip.getControl(FloatControl.Type.MASTER_GAIN);
            float v = Math.max(1, Math.min(100, volume)) / 100.0f;
            float db = (float) (20.0 * Math.log10(v));
            gain.setValue(Math.max(gain.getMinimum(), Math.min(gain.getMaximum(), db)));
        } catch (Exception ignored) {
        }
    }

    private void applyVolume() {
        for (Clip clip : voices) applyVolume(clip);
    }

    @Override public void stop() {
        for (Clip clip : voices) {
            if (clip.isRunning()) clip.stop();
        }
    }

    @Override public int getVolume() { return volume; }

    @Override public void setVolume(int v) {
        volume = v;
        applyVolume();
    }

    @Override public int getPan() { return pan; }
    @Override public void setPan(int p) { pan = p; }
    @Override public boolean isPlaying() {
        for (Clip clip : voices) if (clip.isRunning()) return true;
        return false;
    }
    @Override public int getFrequency() { return frequency; }
    @Override public void setFrequency(int f) { frequency = f; }

    @Override public void start(int loop) {
        Clip clip = freeVoice();
        applyVolume(clip);
        clip.setFramePosition(0);
        if (loop > 0) clip.loop(loop - 1);
        else clip.start();
    }

    @Override public void start(int loop, int volume) {
        setVolume(volume);
        start(loop);
    }

    @Override public void start(boolean loop) { start(loop ? 1 : 0); }
    @Override public void start() { start(0); }
    @Override public boolean getIsPlaying() { return isPlaying(); }

    @Override public WTObject getOwner() { return null; }
    @Override public boolean isValid() { return true; }
    @Override public void setOnLoad(WTOnLoadEvent event) {}
    @Override public boolean getIsValid() { return true; }
    @Override public int getObjectType() { return 0; }
    @Override public WTObject duplicate() { return this; }
    @Override public boolean isLoaded() { return true; }
    @Override public boolean getIsLoaded() { return true; }
    @Override public wildtangent.webdriver.WT getCreator() { return Backend.current() == null ? null : Backend.current().wt(); }
    @Override public int getErrorNumber() { return 0; }
    @Override public void setErrorNumber(int n) {}
    @Override public String getName() { return name; }
    @Override public void setName(String n) {}
    @Override public void setUserData(Object data) {}
    @Override public Object getUserData() { return null; }
}
