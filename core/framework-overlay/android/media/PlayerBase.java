package android.media;

/**
 * What Android's players have in common, as far as it is asked here: the shapes of their volume (VolumeShaper). What else its class is, the audio service's hold on a
 * player -- its attributes, its state --, is megler.Sounding's.
 */
public abstract class PlayerBase {
    protected PlayerBase() {}
    abstract int playerApplyVolumeShaper(VolumeShaper.Configuration configuration, VolumeShaper.Operation operation);
    abstract VolumeShaper.State playerGetVolumeShaperState(int id);
    /** What Android says to an app that still names a stream, where it is one that it may name (setAudioStreamType). */
    static void deprecateStreamTypeForPlayback(int streamType, String className, String opName) throws IllegalArgumentException {
        if (streamType == AudioManager.STREAM_ACCESSIBILITY) throw new IllegalArgumentException("Use of STREAM_ACCESSIBILITY is reserved for volume control");
        android.util.Log.w(className, "Use of stream types is deprecated for operations other than volume control");
        android.util.Log.w(className, "See the documentation of " + opName + " for what to use instead with android.media.AudioAttributes to qualify your playback use case");
    }
}
