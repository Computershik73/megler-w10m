// Megler: new in the overlay. The phone's default sounds -- a ringtone's, a notification's, an alarm's -- which Android has as files of the system's
// (/system/media/audio) and lists in MediaStore's internal volume. Megler had none: RingtoneManager.getRingtone answered null, and an app that plays the
// default sound itself, as every example of it does (RingtoneManager.getRingtone(context, uri).play()), ended there; an alarm clock set to the default
// alarm rang without a sound; Android's Settings named each default sound "None".
//
// They are made here, by their notes, for no file of Android's is needed so: a phrase of a marimba's for the ringtone, two small bells for a notification,
// four short tones and a pause for the alarm. Each is written as a WAV file into the app's cache (cache/megler-sounds) when it is first opened, half a
// second of a phone's processor at the most, and stays there. What names them:
//
//   content://media/internal/audio/media/1 to 3    each as MediaStore has it (megler.MediaProvider: rows, open): its title, its kind, its file
//   content://settings/system/ringtone, notification_sound, alarm_alert    the default of each kind, and with "_cache" after it Android's copy
//                                                   (megler.SettingsProvider: openDefault), which MediaPlayer and SoundPool open like any other address
//
// A sound an app has made the default itself (RingtoneManager.setActualDefaultRingtoneUri) is the default in that app.
//
// The four sounds a camera makes (MediaActionSound: its shutter, the focus found, a film begun and ended) are made here too, and are in no list.
package megler;

import android.media.RingtoneManager;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;

public final class Sounds {
    private Sounds() {}

    public static final int RINGTONE = 1, NOTIFICATION = 2, ALARM = 3;
    private static final String[] TITLES = { "Megler Marimba", "Megler Bells", "Megler Alarm" };
    private static final String[] FILES = { "ringtone", "notification", "alarm", "camera_click", "camera_focus", "VideoRecord", "VideoStop" };
    /* What each lasts, in milliseconds. */
    private static final int[] LENGTHS = { 4800, 1100, 2400, 200, 260, 300, 460 };
    private static final int RATE = 22050;

    /** The sound of a RingtoneManager type; 0 for none of them, the ringtone for more than one. */
    public static int ofType(int type) {
        if ((type & RingtoneManager.TYPE_RINGTONE) != 0) return RINGTONE;
        if ((type & RingtoneManager.TYPE_NOTIFICATION) != 0) return NOTIFICATION;
        return (type & RingtoneManager.TYPE_ALARM) != 0 ? ALARM : 0;
    }

    public static Uri uri(int id) { return Uri.parse("content://media/internal/audio/media/" + id); }

    /** The sound a default sound's address in the settings opens ("ringtone", "ringtone_cache"...); FileNotFoundException for any other. */
    static ParcelFileDescriptor openDefault(String setting, String mode) throws FileNotFoundException {
        String of = setting != null && setting.endsWith("_cache") ? setting.substring(0, setting.length() - 6) : setting;
        int type = "ringtone".equals(of) ? RingtoneManager.TYPE_RINGTONE : "notification_sound".equals(of) ? RingtoneManager.TYPE_NOTIFICATION
                 : "alarm_alert".equals(of) ? RingtoneManager.TYPE_ALARM : 0;
        if (type == 0) throw new FileNotFoundException("Direct file access no longer supported; ringtone playback is available through android.media.Ringtone");
        if (mode != null && !"r".equals(mode)) throw new FileNotFoundException("The default sounds can only be read");
        Uri actual = RingtoneManager.getActualDefaultRingtoneUri(ContextImpl.app(), type);
        if (actual == null) throw new FileNotFoundException("No default sound of this kind");
        if ("settings".equals(actual.getAuthority())) return open(ofType(type));   /* (one that names itself) */
        return ContextImpl.app().getContentResolver().openFileDescriptor(actual, "r");
    }

    /** The file of one of MediaActionSound's sounds (SHUTTER_CLICK, 0, to STOP_VIDEO_RECORDING, 3). */
    public static String action(int name) { return quietly(TITLES.length + 1 + name).getPath(); }

    /** The sound MediaStore's internal volume has by this id. */
    static ParcelFileDescriptor open(long id) throws FileNotFoundException {
        if (id < 1 || id > TITLES.length) throw new FileNotFoundException("No sound of the phone's has the number " + id);
        return ParcelFileDescriptor.open(file((int) id), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    /**
     * The internal volume's sounds as a table for an app's query (megler.MediaProvider), a row each with `columns`; their files are there when `made`,
     * for an app that opens them by their path.
     */
    static String rows(String[] columns, boolean made) {
        StringBuilder all = new StringBuilder();
        for (int id = 1; id <= TITLES.length; id++) {
            File f = made ? quietly(id) : place(id);
            all.append(id == 1 ? "SELECT " : " UNION ALL SELECT ");
            for (int k = 0; k < columns.length; k++) {
                String c = columns[k], v;
                switch (c) {
                case "_id": v = Integer.toString(id); break;
                case "_data": v = text(f.getPath()); break;
                case "_display_name": v = text(f.getName()); break;
                case "title": case "title_key": v = text(TITLES[id - 1]); break;
                case "mime_type": v = text("audio/x-wav"); break;
                case "media_type": v = "2"; break;
                case "duration": v = Integer.toString(LENGTHS[id - 1]); break;
                case "_size": v = Long.toString(44 + 2L * samples(id)); break;
                case "artist": case "album": v = text("Megler"); break;
                case "volume_name": v = text("internal"); break;
                case "is_ringtone": v = id == RINGTONE ? "1" : "0"; break;
                case "is_notification": v = id == NOTIFICATION ? "1" : "0"; break;
                case "is_alarm": v = id == ALARM ? "1" : "0"; break;
                default: v = c.startsWith("is_") || c.equals("date_added") || c.equals("date_modified") ? "0" : "NULL"; break;
                }
                all.append(k == 0 ? "" : ", ").append(v).append(" AS ").append(c);
            }
        }
        return all.toString();
    }
    private static String text(String s) { return android.database.DatabaseUtils.sqlEscapeString(s); }

    // ------------------------------------------------------------------------------------------------------------ the files

    private static int samples(int id) { return (int) ((long) LENGTHS[id - 1] * RATE / 1000); }
    private static File place(int id) { return new File(new File(ContextImpl.app().getCacheDir(), "megler-sounds"), FILES[id - 1] + ".wav"); }
    private static File quietly(int id) {
        try { return file(id); } catch (FileNotFoundException e) { return place(id); }
    }

    private static synchronized File file(int id) throws FileNotFoundException {
        File f = place(id);
        if (f.length() == 44 + 2L * samples(id)) return f;
        f.getParentFile().mkdirs();
        // (Whole under its name, or not there: another of the app's processes may be making it too.)
        File next = new File(f.getPath() + "." + android.os.Process.myPid());
        try (FileOutputStream out = new FileOutputStream(next)) {
            out.write(wave(id));
        } catch (IOException e) {
            next.delete();
            throw (FileNotFoundException) new FileNotFoundException("The default sound could not be made: " + e).initCause(e);
        }
        if (!next.renameTo(f)) {
            next.delete();
            if (!f.isFile()) throw new FileNotFoundException("The default sound could not be put at " + f);
        }
        return f;
    }

    // ------------------------------------------------------------------------------------------------------------ the notes

    /* What a struck bar and a small bell ring with: each part's pitch over the note's, how loud it is, and in how many seconds it falls to a third. */
    private static final double[] BAR = { 1, 1, .30, 3.93, .28, .07, 9.2, .08, .03 };
    private static final double[] BELL = { 1, 1, .34, 2.0, .42, .22, 3.01, .20, .12, 4.17, .08, .06 };

    /* A note into `v` at `at` seconds. */
    private static void strike(float[] v, double at, double hertz, double loud, double[] rings) {
        for (int p = 0; p < rings.length; p += 3) {
            double turn = 2 * Math.PI * hertz * rings[p] / RATE, fall = Math.exp(-1 / (rings[p + 2] * RATE));
            if (hertz * rings[p] > RATE * .45) continue;
            // (A sine by turning a point round, for a processor that takes long over Math.sin.)
            double c = Math.cos(turn) * fall, s = Math.sin(turn) * fall, x = loud * rings[p + 1], y = 0;
            for (int i = (int) (at * RATE), n = 0; i < v.length && x * x + y * y > 1e-8; i++, n++) {
                v[i] += (float) (n < 40 ? y * n / 40 : y);
                double nx = x * c - y * s;
                y = x * s + y * c;
                x = nx;
            }
        }
    }

    /* A tone that is as loud to its end. */
    private static void tone(float[] v, double at, double seconds, double hertz, double loud) {
        int from = (int) (at * RATE), n = (int) (seconds * RATE), edge = RATE / 200;
        for (int i = 0; i < n && from + i < v.length; i++) {
            double t = 2 * Math.PI * hertz * i / RATE, soft = Math.min(1, Math.min(i, n - i) / (double) edge);
            v[from + i] += (float) (loud * soft * (Math.sin(t) + .3 * Math.sin(3 * t) + .12 * Math.sin(5 * t)));
        }
    }

    /* The clap of a shutter: noise that dies away, the duller the lower `bright` is. */
    private static void clap(float[] v, double at, double rings, double loud, double bright) {
        double fall = Math.exp(-1 / (rings * RATE)), now = loud, low = 0;
        int seed = 20261229;
        for (int i = (int) (at * RATE); i < v.length && now > 1e-4; i++, now *= fall) {
            seed = seed * 1103515245 + 12345;
            low += bright * ((seed >> 16 & 0x7FFF) / 16383.5 - 1 - low);
            v[i] += (float) (now * low);
        }
    }

    private static byte[] wave(int id) {
        float[] v = new float[samples(id)];
        if (id == RINGTONE) {
            double[] phrase = { 659.26, 783.99, 1046.5, 783.99, 1318.5, 1046.5, 880, 1046.5 };
            for (int again = 0; again < 2; again++)
                for (int k = 0; k < phrase.length; k++) {
                    strike(v, again * 2.4 + k * .2, phrase[k], k % 2 == 0 ? 1 : .7, BAR);
                    if (k % 4 == 0) strike(v, again * 2.4 + k * .2, phrase[k] / 4, .5, BAR);
                }
        } else if (id == NOTIFICATION) {
            strike(v, 0, 1046.5, 1, BELL);
            strike(v, .13, 1568, .9, BELL);
        } else if (id == 4) {
            clap(v, 0, .006, 1, .8);
            clap(v, .055, .016, .8, .45);
        } else if (id == 5) {
            tone(v, 0, .05, 2093, .8);
            tone(v, .1, .05, 2093, .8);
        } else if (id == 6) {
            tone(v, 0, .12, 1318.5, 1);
        } else if (id == 7) {
            tone(v, 0, .1, 1318.5, 1);
            tone(v, .16, .1, 1318.5, 1);
        } else {
            for (int again = 0; again < 3; again++)
                for (int k = 0; k < 4; k++) tone(v, again * .8 + k * .11, .07, 1760, 1);
        }
        float most = 0;
        for (float x : v) most = Math.max(most, Math.abs(x));
        byte[] out = new byte[44 + 2 * v.length];
        String head = "RIFF....WAVEfmt ....................data....";
        for (int i = 0; i < head.length(); i++) out[i] = (byte) head.charAt(i);
        put(out, 4, 36 + 2 * v.length, 4);
        put(out, 16, 16, 4);
        put(out, 20, 1, 2);
        put(out, 22, 1, 2);
        put(out, 24, RATE, 4);
        put(out, 28, 2 * RATE, 4);
        put(out, 32, 2, 2);
        put(out, 34, 16, 2);
        put(out, 40, 2 * v.length, 4);
        for (int i = 0; i < v.length; i++) put(out, 44 + 2 * i, Math.round(v[i] / most * .7f * 32767), 2);
        return out;
    }
    private static void put(byte[] out, int at, int value, int bytes) {
        for (int i = 0; i < bytes; i++) out[at + i] = (byte) (value >> 8 * i);
    }
}
