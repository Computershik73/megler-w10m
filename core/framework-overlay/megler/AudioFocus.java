// Megler: the sound's focus among an app's own players, as Android's audio service has it (MediaFocusControl, FocusRequester):
// whoever asks for it has it, and who had it is told what it lost, by what the new one asked for -- for good (which takes it
// off the list), for a while, or that it may go on quieter -- and has it back when the new one lets go. It was granted to all
// and told to none: a page's video, a voice message or an advertisement began, and what had played before went on beside it.
//
// The process's own only. What another app plays is Windows' to settle: on a phone it lets one be heard in the background.
package megler;

import android.media.AudioManager;
import android.os.Handler;

import java.util.ArrayList;

public final class AudioFocus {
    private AudioFocus() {}

    private static final class Holder {
        final AudioManager.OnAudioFocusChangeListener listener;
        final Handler handler;
        final int gain;
        int lost;                               // what it was told it lost, 0: it has it
        Holder(AudioManager.OnAudioFocusChangeListener listener, Handler handler, int gain) { this.listener = listener; this.handler = handler; this.gain = gain; }
        void tell(int change) { if (listener != null) handler.post(() -> listener.onAudioFocusChange(change)); }
    }
    private static final ArrayList<Holder> sHolders = new ArrayList<>();       // the last one has it

    /** `listener`: null for one that wants to hear nothing. `handler`: where it hears. */
    public static int request(AudioManager.OnAudioFocusChangeListener listener, Handler handler, int gain) {
        if (gain < AudioManager.AUDIOFOCUS_GAIN || gain > AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE) return AudioManager.AUDIOFOCUS_REQUEST_FAILED;
        synchronized (sHolders) {
            final Holder top = sHolders.isEmpty() ? null : sHolders.get(sHolders.size() - 1);
            if (top != null && top.listener == listener && top.gain == gain) return AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
            remove(listener);
            for (Holder h : sHolders) {
                final int loses = loss(gain, h.lost);
                if (loses != h.lost) { h.lost = loses; h.tell(loses); }
            }
            for (int i = sHolders.size() - 1; i >= 0; i--) if (sHolders.get(i).lost == AudioManager.AUDIOFOCUS_LOSS) sHolders.remove(i);
            sHolders.add(new Holder(listener, handler, gain));
        }
        return AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    /* FocusRequester.focusLossForGainRequest: what is lost for good stays so, and what is lost for a while is not given back by a softer request. */
    private static int loss(int gain, int lost) {
        if (gain == AudioManager.AUDIOFOCUS_GAIN || lost == AudioManager.AUDIOFOCUS_LOSS) return AudioManager.AUDIOFOCUS_LOSS;
        if (gain == AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK && lost != AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) return AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK;
        return AudioManager.AUDIOFOCUS_LOSS_TRANSIENT;
    }

    private static boolean remove(AudioManager.OnAudioFocusChangeListener listener) {
        for (int i = sHolders.size() - 1; i >= 0; i--) {
            if (sHolders.get(i).listener != listener) continue;
            sHolders.remove(i);
            return i == sHolders.size();
        }
        return false;
    }

    /** Let go of: the one before has it again, and hears so. */
    public static int abandon(AudioManager.OnAudioFocusChangeListener listener) {
        synchronized (sHolders) {
            if (remove(listener) && !sHolders.isEmpty()) {
                final Holder top = sHolders.get(sHolders.size() - 1);
                top.lost = 0;
                top.tell(AudioManager.AUDIOFOCUS_GAIN);
            }
        }
        return AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }
}
