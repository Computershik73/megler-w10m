// Overlay of core/framework/src/android/media/MediaCodecList.java (tools/build-framework.sh).
// It differs in infos(): every decoder is listed only when megler.MediaCodecNative.supported says its type can be decoded;
// the original listed H.264, AAC and MP3 always and asked only for HEVC.
//
// Why. The list must be what MediaCodec can make, and here that is whatever the shell's decoders are (megler_codec_host in
// megler.h; core/src/drivers/mg_java_media.c asks it in supported()), which a phone may lack one of. With none the list is
// empty, which Android allows: an app finds no decoder and createDecoderByType throws IOException, as on a phone without
// one. Before, AIDA64's Codecs page listed three decoders that could not be made.
//
// And each picture decoder's VideoCapabilities, and the level each of its profiles is given, are the device's own
// (megler.MediaCodecNative.limits: what the shell finds this device's decoder takes, as a phone's media_codecs.xml says it),
// where the original's said 4096 x 4096, 4K at 60 and level 5.2 on every phone, a Lumia 650 too. AAC's profiles take in
// AAC-LD, AAC-ELD and xHE-AAC as well, which the core decodes with libxaac where the shell's (Windows') decoder does not
// (core/src/xaac/mg_xaac.h), as Android's AAC decoder lists them. VP9 and VP8, which every Android phone decodes and
// Windows 10 Mobile does not, are libvpx's (core/src/vpx/mg_vpx.h): software, and said to be. They are Android's own decoders
// of the two, the same library, and have its names for them, c2.android.vp9.decoder and c2.android.vp8.decoder: apps know the
// software decoders they may use by name. YouTube's settings (21.45.90, from its server) name five of VP9, Android's among them,
// and a video that comes in the quality asked for in VP9 alone never began where it had none of those: its server found no
// picture to send (sabr.no_video_selected), and the player asked anew, without end. The sounds every phone decodes whatever its chips are
// -- plain sound, the telephone's, FLAC (megler.media.Sounds), and Opus, by the library that is Android's decoder of it as well and by
// its name (core/src/opus/mg_opus.h) -- are in it too, and a decoder of Android's own asked for by its
// name (c2.android.aac.decoder, OMX.google.h264.decoder) is the one for that type here.
//
// And each is listed twice, as every phone since Android 10 lists its own: by its name, and by one of the kind from before, an
// alias (a phone's media_codecs.xml: c2.android.avc.decoder is OMX.google.h264.decoder too). ijkplayer goes by the name: a
// codec whose name does not begin with "OMX." is no standard one to it ("unaccetable codec: c2.megler.avc.decoder"), and
// Bilibili's films were decoded on the processor (issue #165). ExoPlayer passes aliases by. Everything else is the original's.
package android.media;

import java.util.ArrayList;

/** The codecs Megler has (see MediaCodecInfo): decoders of H.264, HEVC, VP9 and VP8 video, AAC, MP3 and Opus audio; an encoder of AAC, and Windows' encoders of H.264 and HEVC. */
public final class MediaCodecList {
    public static final int REGULAR_CODECS = 0, ALL_CODECS = 1;
    private static MediaCodecInfo[] sInfos;
    static synchronized MediaCodecInfo[] infos() {
        if (sInfos == null) {
            int[] avc = {
                MediaCodecInfo.CodecProfileLevel.AVCProfileConstrainedBaseline, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline,
                MediaCodecInfo.CodecProfileLevel.AVCProfileMain, MediaCodecInfo.CodecProfileLevel.AVCProfileConstrainedHigh,
                MediaCodecInfo.CodecProfileLevel.AVCProfileHigh,
            };
            int[] hevc = { MediaCodecInfo.CodecProfileLevel.HEVCProfileMain, MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 };
            ArrayList<MediaCodecInfo> l = new ArrayList<>();
            if (megler.MediaCodecNative.supported(MediaFormat.MIMETYPE_VIDEO_AVC))
                l.add(new MediaCodecInfo("c2.megler.avc.decoder", false, MediaCodecInfo.CodecCapabilities.video(MediaFormat.MIMETYPE_VIDEO_AVC, avc, video(MediaFormat.MIMETYPE_VIDEO_AVC))));
            if (megler.MediaCodecNative.supported(MediaFormat.MIMETYPE_VIDEO_HEVC))
                l.add(new MediaCodecInfo("c2.megler.hevc.decoder", false, MediaCodecInfo.CodecCapabilities.video(MediaFormat.MIMETYPE_VIDEO_HEVC, hevc, video(MediaFormat.MIMETYPE_VIDEO_HEVC))));
            vpx(l, "c2.android.vp9.decoder", MediaFormat.MIMETYPE_VIDEO_VP9, MediaCodecInfo.CodecProfileLevel.VP9Profile0);
            vpx(l, "c2.android.vp8.decoder", MediaFormat.MIMETYPE_VIDEO_VP8, MediaCodecInfo.CodecProfileLevel.VP8ProfileMain);
            if (megler.MediaCodecNative.supported(MediaFormat.MIMETYPE_AUDIO_AAC))
                l.add(new MediaCodecInfo("c2.megler.aac.decoder", false, MediaCodecInfo.CodecCapabilities.audio(MediaFormat.MIMETYPE_AUDIO_AAC, 8,
                    new int[] { MediaCodecInfo.CodecProfileLevel.AACObjectLC, MediaCodecInfo.CodecProfileLevel.AACObjectHE, MediaCodecInfo.CodecProfileLevel.AACObjectHE_PS,
                                MediaCodecInfo.CodecProfileLevel.AACObjectLD, MediaCodecInfo.CodecProfileLevel.AACObjectELD, MediaCodecInfo.CodecProfileLevel.AACObjectXHE })));
            if (megler.MediaCodecNative.supported(MediaFormat.MIMETYPE_AUDIO_MPEG))
                l.add(new MediaCodecInfo("c2.megler.mp3.decoder", false, MediaCodecInfo.CodecCapabilities.audio(MediaFormat.MIMETYPE_AUDIO_MPEG, 2, new int[0])));
            if (megler.MediaCodecNative.supported(MediaFormat.MIMETYPE_AUDIO_OPUS)) {
                final MediaCodecInfo.CodecCapabilities opus = MediaCodecInfo.CodecCapabilities.audio(MediaFormat.MIMETYPE_AUDIO_OPUS, 8, new int[0]);
                opus.mAudio.mRates = new int[] { 8000, 12000, 16000, 24000, 48000 };
                opus.mAudio.mBits = new android.util.Range<>(6000, 510000);
                l.add(new MediaCodecInfo("c2.android.opus.decoder", false, opus));
            }
            for (String kind : megler.media.Sounds.KINDS)
                l.add(new MediaCodecInfo("c2.megler." + kind.substring(6).replace('-', '.') + ".decoder", false, MediaCodecInfo.CodecCapabilities.sound(kind, 8, kind.startsWith("audio/g711") ? 48000 : 655350)));
            l.add(new MediaCodecInfo("c2.android.aac.encoder", true, MediaCodecInfo.CodecCapabilities.encoder(MediaFormat.MIMETYPE_AUDIO_AAC, 2,
                new int[] { MediaCodecInfo.CodecProfileLevel.AACObjectLC }, megler.media.AacEncoder.RATES, 8000, 320000)));
            pictures(l, "c2.megler.avc.encoder", MediaFormat.MIMETYPE_VIDEO_AVC, new int[] { MediaCodecInfo.CodecProfileLevel.AVCProfileConstrainedBaseline,
                MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline, MediaCodecInfo.CodecProfileLevel.AVCProfileMain });
            pictures(l, "c2.megler.hevc.encoder", MediaFormat.MIMETYPE_VIDEO_HEVC, new int[] { MediaCodecInfo.CodecProfileLevel.HEVCProfileMain });
            sInfos = new MediaCodecInfo[2 * l.size()];
            for (int i = 0; i < l.size(); i++) {
                sInfos[2 * i] = l.get(i);
                sInfos[2 * i + 1] = new MediaCodecInfo(l.get(i), before(l.get(i).getName()));
            }
        }
        return sInfos;
    }
    /** A codec's name as Android named its like before Android 10. */
    private static String before(String name) {
        return name.startsWith("c2.android.") ? "OMX.google." + name.substring(11).replace("avc.", "h264.") : "OMX." + name.substring(3);
    }
    /** The shell's encoder of pictures of a kind, where it has one (megler.media.PictureEncoder). */
    private static void pictures(ArrayList<MediaCodecInfo> l, String name, String mime, int[] profiles) {
        final int[] most = new int[4];
        if (!megler.media.PictureEncoder.limits(mime, most)) return;
        final MediaCodecInfo i = new MediaCodecInfo(name, true, MediaCodecInfo.CodecCapabilities.pictures(mime, profiles, new MediaCodecInfo.VideoCapabilities(mime, most[0], most[1], most[2])));
        i.mMeglerSoftware = most[3] == 0;
        l.add(i);
    }
    private static void vpx(ArrayList<MediaCodecInfo> l, String name, String mime, int profile) {
        if (!megler.MediaCodecNative.supported(mime)) return;
        MediaCodecInfo i = new MediaCodecInfo(name, false, MediaCodecInfo.CodecCapabilities.video(mime, new int[] { profile }, video(mime)));
        i.mMeglerSoftware = true;
        l.add(i);
    }
    /** The device's limits for a picture decoder of `mime` (megler.MediaCodecNative.limits). */
    private static MediaCodecInfo.VideoCapabilities video(String mime) {
        int[] l = new int[4];
        megler.MediaCodecNative.limits(mime, l);
        return new MediaCodecInfo.VideoCapabilities(mime, l[0], l[1], l[2]);
    }
    public MediaCodecList(int kind) {}
    public static int getCodecCount() { return infos().length; }
    public static MediaCodecInfo getCodecInfoAt(int i) { MediaCodecInfo[] a = infos(); if (i < 0 || i >= a.length) throw new IllegalArgumentException(); return a[i]; }
    public static MediaCodecInfo getInfoFor(String name) {
        for (MediaCodecInfo i : infos()) if (i.getName().equals(name)) return i;
        /* (Android's own by their names, those of before too.) */
        final String own = name.startsWith("c2.android.") ? name.substring(11) : name.startsWith("OMX.google.") ? name.substring(11).replace("h264.", "avc.") : null;
        if (own != null) for (MediaCodecInfo i : infos()) if (i.getName().equals("c2.megler." + own) || i.getName().equals("c2.android." + own)) return i;
        return null;
    }
    public MediaCodecInfo[] getCodecInfos() { return infos().clone(); }
    public String findDecoderForFormat(MediaFormat f) {
        String mime = f.getString(MediaFormat.KEY_MIME);
        if (mime == null) return null;
        return find(mime, f, false);
    }
    private static String find(String mime, MediaFormat f, boolean encoder) {
        for (MediaCodecInfo i : infos()) {
            if (i.isEncoder() != encoder) continue;
            for (String t : i.getSupportedTypes()) if (t.equalsIgnoreCase(mime) && i.getCapabilitiesForType(t).isFormatSupported(f)) return i.getName();
        }
        return null;
    }
    public String findEncoderForFormat(MediaFormat f) {
        final String mime = f.getString(MediaFormat.KEY_MIME);
        return mime == null ? null : find(mime, f, true);
    }
}
