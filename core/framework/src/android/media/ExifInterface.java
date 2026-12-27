package android.media;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import megler.media.Bytes;

/** What cameras write into their pictures -- when it was taken and where, how it is to be turned, with what lens -- read out of JPEG, PNG, WebP, HEIF and the raw kinds built like TIFF, and written into the first three. */
public class ExifInterface {
    public static final int ORIENTATION_FLIP_HORIZONTAL = 2;
    public static final int ORIENTATION_FLIP_VERTICAL = 4;
    public static final int ORIENTATION_NORMAL = 1;
    public static final int ORIENTATION_ROTATE_180 = 3;
    public static final int ORIENTATION_ROTATE_270 = 8;
    public static final int ORIENTATION_ROTATE_90 = 6;
    public static final int ORIENTATION_TRANSPOSE = 5;
    public static final int ORIENTATION_TRANSVERSE = 7;
    public static final int ORIENTATION_UNDEFINED = 0;
    public static final int STREAM_TYPE_EXIF_DATA_ONLY = 1;
    public static final int STREAM_TYPE_FULL_IMAGE_DATA = 0;
    public static final String TAG_APERTURE = "FNumber";
    public static final String TAG_APERTURE_VALUE = "ApertureValue";
    public static final String TAG_ARTIST = "Artist";
    public static final String TAG_BITS_PER_SAMPLE = "BitsPerSample";
    public static final String TAG_BRIGHTNESS_VALUE = "BrightnessValue";
    public static final String TAG_CFA_PATTERN = "CFAPattern";
    public static final String TAG_COLOR_SPACE = "ColorSpace";
    public static final String TAG_COMPONENTS_CONFIGURATION = "ComponentsConfiguration";
    public static final String TAG_COMPRESSED_BITS_PER_PIXEL = "CompressedBitsPerPixel";
    public static final String TAG_COMPRESSION = "Compression";
    public static final String TAG_CONTRAST = "Contrast";
    public static final String TAG_COPYRIGHT = "Copyright";
    public static final String TAG_CUSTOM_RENDERED = "CustomRendered";
    public static final String TAG_DATETIME = "DateTime";
    public static final String TAG_DATETIME_DIGITIZED = "DateTimeDigitized";
    public static final String TAG_DATETIME_ORIGINAL = "DateTimeOriginal";
    public static final String TAG_DEFAULT_CROP_SIZE = "DefaultCropSize";
    public static final String TAG_DEVICE_SETTING_DESCRIPTION = "DeviceSettingDescription";
    public static final String TAG_DIGITAL_ZOOM_RATIO = "DigitalZoomRatio";
    public static final String TAG_DNG_VERSION = "DNGVersion";
    public static final String TAG_EXIF_VERSION = "ExifVersion";
    public static final String TAG_EXPOSURE_BIAS_VALUE = "ExposureBiasValue";
    public static final String TAG_EXPOSURE_INDEX = "ExposureIndex";
    public static final String TAG_EXPOSURE_MODE = "ExposureMode";
    public static final String TAG_EXPOSURE_PROGRAM = "ExposureProgram";
    public static final String TAG_EXPOSURE_TIME = "ExposureTime";
    public static final String TAG_FILE_SOURCE = "FileSource";
    public static final String TAG_FLASH = "Flash";
    public static final String TAG_FLASHPIX_VERSION = "FlashpixVersion";
    public static final String TAG_FLASH_ENERGY = "FlashEnergy";
    public static final String TAG_FOCAL_LENGTH = "FocalLength";
    public static final String TAG_FOCAL_LENGTH_IN_35MM_FILM = "FocalLengthIn35mmFilm";
    public static final String TAG_FOCAL_PLANE_RESOLUTION_UNIT = "FocalPlaneResolutionUnit";
    public static final String TAG_FOCAL_PLANE_X_RESOLUTION = "FocalPlaneXResolution";
    public static final String TAG_FOCAL_PLANE_Y_RESOLUTION = "FocalPlaneYResolution";
    public static final String TAG_F_NUMBER = "FNumber";
    public static final String TAG_GAIN_CONTROL = "GainControl";
    public static final String TAG_GPS_ALTITUDE = "GPSAltitude";
    public static final String TAG_GPS_ALTITUDE_REF = "GPSAltitudeRef";
    public static final String TAG_GPS_AREA_INFORMATION = "GPSAreaInformation";
    public static final String TAG_GPS_DATESTAMP = "GPSDateStamp";
    public static final String TAG_GPS_DEST_BEARING = "GPSDestBearing";
    public static final String TAG_GPS_DEST_BEARING_REF = "GPSDestBearingRef";
    public static final String TAG_GPS_DEST_DISTANCE = "GPSDestDistance";
    public static final String TAG_GPS_DEST_DISTANCE_REF = "GPSDestDistanceRef";
    public static final String TAG_GPS_DEST_LATITUDE = "GPSDestLatitude";
    public static final String TAG_GPS_DEST_LATITUDE_REF = "GPSDestLatitudeRef";
    public static final String TAG_GPS_DEST_LONGITUDE = "GPSDestLongitude";
    public static final String TAG_GPS_DEST_LONGITUDE_REF = "GPSDestLongitudeRef";
    public static final String TAG_GPS_DIFFERENTIAL = "GPSDifferential";
    public static final String TAG_GPS_DOP = "GPSDOP";
    public static final String TAG_GPS_IMG_DIRECTION = "GPSImgDirection";
    public static final String TAG_GPS_IMG_DIRECTION_REF = "GPSImgDirectionRef";
    public static final String TAG_GPS_LATITUDE = "GPSLatitude";
    public static final String TAG_GPS_LATITUDE_REF = "GPSLatitudeRef";
    public static final String TAG_GPS_LONGITUDE = "GPSLongitude";
    public static final String TAG_GPS_LONGITUDE_REF = "GPSLongitudeRef";
    public static final String TAG_GPS_MAP_DATUM = "GPSMapDatum";
    public static final String TAG_GPS_MEASURE_MODE = "GPSMeasureMode";
    public static final String TAG_GPS_PROCESSING_METHOD = "GPSProcessingMethod";
    public static final String TAG_GPS_SATELLITES = "GPSSatellites";
    public static final String TAG_GPS_SPEED = "GPSSpeed";
    public static final String TAG_GPS_SPEED_REF = "GPSSpeedRef";
    public static final String TAG_GPS_STATUS = "GPSStatus";
    public static final String TAG_GPS_TIMESTAMP = "GPSTimeStamp";
    public static final String TAG_GPS_TRACK = "GPSTrack";
    public static final String TAG_GPS_TRACK_REF = "GPSTrackRef";
    public static final String TAG_GPS_VERSION_ID = "GPSVersionID";
    public static final String TAG_IMAGE_DESCRIPTION = "ImageDescription";
    public static final String TAG_IMAGE_LENGTH = "ImageLength";
    public static final String TAG_IMAGE_UNIQUE_ID = "ImageUniqueID";
    public static final String TAG_IMAGE_WIDTH = "ImageWidth";
    public static final String TAG_INTEROPERABILITY_INDEX = "InteroperabilityIndex";
    public static final String TAG_ISO = "ISOSpeedRatings";
    public static final String TAG_ISO_SPEED_RATINGS = "ISOSpeedRatings";
    public static final String TAG_JPEG_INTERCHANGE_FORMAT = "JPEGInterchangeFormat";
    public static final String TAG_JPEG_INTERCHANGE_FORMAT_LENGTH = "JPEGInterchangeFormatLength";
    public static final String TAG_LIGHT_SOURCE = "LightSource";
    public static final String TAG_MAKE = "Make";
    public static final String TAG_MAKER_NOTE = "MakerNote";
    public static final String TAG_MAX_APERTURE_VALUE = "MaxApertureValue";
    public static final String TAG_METERING_MODE = "MeteringMode";
    public static final String TAG_MODEL = "Model";
    public static final String TAG_NEW_SUBFILE_TYPE = "NewSubfileType";
    public static final String TAG_OECF = "OECF";
    public static final String TAG_OFFSET_TIME = "OffsetTime";
    public static final String TAG_OFFSET_TIME_DIGITIZED = "OffsetTimeDigitized";
    public static final String TAG_OFFSET_TIME_ORIGINAL = "OffsetTimeOriginal";
    public static final String TAG_ORF_ASPECT_FRAME = "AspectFrame";
    public static final String TAG_ORF_PREVIEW_IMAGE_LENGTH = "PreviewImageLength";
    public static final String TAG_ORF_PREVIEW_IMAGE_START = "PreviewImageStart";
    public static final String TAG_ORF_THUMBNAIL_IMAGE = "ThumbnailImage";
    public static final String TAG_ORIENTATION = "Orientation";
    public static final String TAG_PHOTOMETRIC_INTERPRETATION = "PhotometricInterpretation";
    public static final String TAG_PIXEL_X_DIMENSION = "PixelXDimension";
    public static final String TAG_PIXEL_Y_DIMENSION = "PixelYDimension";
    public static final String TAG_PLANAR_CONFIGURATION = "PlanarConfiguration";
    public static final String TAG_PRIMARY_CHROMATICITIES = "PrimaryChromaticities";
    public static final String TAG_REFERENCE_BLACK_WHITE = "ReferenceBlackWhite";
    public static final String TAG_RELATED_SOUND_FILE = "RelatedSoundFile";
    public static final String TAG_RESOLUTION_UNIT = "ResolutionUnit";
    public static final String TAG_ROWS_PER_STRIP = "RowsPerStrip";
    public static final String TAG_RW2_ISO = "ISO";
    public static final String TAG_RW2_JPG_FROM_RAW = "JpgFromRaw";
    public static final String TAG_RW2_SENSOR_BOTTOM_BORDER = "SensorBottomBorder";
    public static final String TAG_RW2_SENSOR_LEFT_BORDER = "SensorLeftBorder";
    public static final String TAG_RW2_SENSOR_RIGHT_BORDER = "SensorRightBorder";
    public static final String TAG_RW2_SENSOR_TOP_BORDER = "SensorTopBorder";
    public static final String TAG_SAMPLES_PER_PIXEL = "SamplesPerPixel";
    public static final String TAG_SATURATION = "Saturation";
    public static final String TAG_SCENE_CAPTURE_TYPE = "SceneCaptureType";
    public static final String TAG_SCENE_TYPE = "SceneType";
    public static final String TAG_SENSING_METHOD = "SensingMethod";
    public static final String TAG_SHARPNESS = "Sharpness";
    public static final String TAG_SHUTTER_SPEED_VALUE = "ShutterSpeedValue";
    public static final String TAG_SOFTWARE = "Software";
    public static final String TAG_SPATIAL_FREQUENCY_RESPONSE = "SpatialFrequencyResponse";
    public static final String TAG_SPECTRAL_SENSITIVITY = "SpectralSensitivity";
    public static final String TAG_STRIP_BYTE_COUNTS = "StripByteCounts";
    public static final String TAG_STRIP_OFFSETS = "StripOffsets";
    public static final String TAG_SUBFILE_TYPE = "SubfileType";
    public static final String TAG_SUBJECT_AREA = "SubjectArea";
    public static final String TAG_SUBJECT_DISTANCE = "SubjectDistance";
    public static final String TAG_SUBJECT_DISTANCE_RANGE = "SubjectDistanceRange";
    public static final String TAG_SUBJECT_LOCATION = "SubjectLocation";
    public static final String TAG_SUBSEC_TIME = "SubSecTime";
    public static final String TAG_SUBSEC_TIME_DIG = "SubSecTimeDigitized";
    public static final String TAG_SUBSEC_TIME_DIGITIZED = "SubSecTimeDigitized";
    public static final String TAG_SUBSEC_TIME_ORIG = "SubSecTimeOriginal";
    public static final String TAG_SUBSEC_TIME_ORIGINAL = "SubSecTimeOriginal";
    public static final String TAG_THUMBNAIL_IMAGE_LENGTH = "ThumbnailImageLength";
    public static final String TAG_THUMBNAIL_IMAGE_WIDTH = "ThumbnailImageWidth";
    public static final String TAG_THUMBNAIL_ORIENTATION = "ThumbnailOrientation";
    public static final String TAG_TRANSFER_FUNCTION = "TransferFunction";
    public static final String TAG_USER_COMMENT = "UserComment";
    public static final String TAG_WHITE_BALANCE = "WhiteBalance";
    public static final String TAG_WHITE_POINT = "WhitePoint";
    public static final String TAG_XMP = "Xmp";
    public static final String TAG_X_RESOLUTION = "XResolution";
    public static final String TAG_Y_CB_CR_COEFFICIENTS = "YCbCrCoefficients";
    public static final String TAG_Y_CB_CR_POSITIONING = "YCbCrPositioning";
    public static final String TAG_Y_CB_CR_SUB_SAMPLING = "YCbCrSubSampling";
    public static final String TAG_Y_RESOLUTION = "YResolution";
    public static final int WHITEBALANCE_AUTO = 0;
    public static final int WHITEBALANCE_MANUAL = 1;
    private static final String TAG = "ExifInterface";

    // ---- the tags: a name, its number in the file, the one or two forms its value has
    private static final int PRIMARY = 0, EXIF = 1, GPS = 2, INTEROP = 3, THUMB = 4, GROUPS = 5;
    private static final int BYTE = 1, STRING = 2, USHORT = 3, ULONG = 4, URATIONAL = 5, SBYTE = 6, UNDEFINED = 7, SSHORT = 8, SLONG = 9, SRATIONAL = 10, SINGLE = 11, DOUBLE = 12;
    private static final int[] SIZES = { 0, 1, 1, 2, 4, 8, 1, 1, 2, 4, 8, 4, 8, 1 };
    private static final int EXIF_POINTER = 34665, GPS_POINTER = 34853, INTEROP_POINTER = 40965;
    private static final String[] NAMED = {
        "NewSubfileType:254:4 SubfileType:255:4 ImageWidth:256:3:4 ImageLength:257:3:4 BitsPerSample:258:3 Compression:259:3 PhotometricInterpretation:262:3 ImageDescription:270:2 Make:271:2 "
            + "Model:272:2 StripOffsets:273:3:4 Orientation:274:3 SamplesPerPixel:277:3 RowsPerStrip:278:3:4 StripByteCounts:279:3:4 XResolution:282:5 YResolution:283:5 PlanarConfiguration:284:3 "
            + "ResolutionUnit:296:3 TransferFunction:301:3 Software:305:2 DateTime:306:2 Artist:315:2 WhitePoint:318:5 PrimaryChromaticities:319:5 SubIFDPointer:330:4 JPEGInterchangeFormat:513:4 "
            + "JPEGInterchangeFormatLength:514:4 YCbCrCoefficients:529:5 YCbCrSubSampling:530:3 YCbCrPositioning:531:3 ReferenceBlackWhite:532:5 Copyright:33432:2 ExifIFDPointer:34665:4 "
            + "GPSInfoIFDPointer:34853:4 SensorTopBorder:4:4 SensorLeftBorder:5:4 SensorBottomBorder:6:4 SensorRightBorder:7:4 ISO:23:3 JpgFromRaw:46:7 Xmp:700:1",
        "ExposureTime:33434:5 FNumber:33437:5 ExposureProgram:34850:3 SpectralSensitivity:34852:2 ISOSpeedRatings:34855:3 OECF:34856:7 ExifVersion:36864:2 DateTimeOriginal:36867:2 "
            + "DateTimeDigitized:36868:2 OffsetTime:36880:2 OffsetTimeOriginal:36881:2 OffsetTimeDigitized:36882:2 ComponentsConfiguration:37121:7 CompressedBitsPerPixel:37122:5 "
            + "ShutterSpeedValue:37377:10 ApertureValue:37378:5 BrightnessValue:37379:10 ExposureBiasValue:37380:10 MaxApertureValue:37381:5 SubjectDistance:37382:5 MeteringMode:37383:3 "
            + "LightSource:37384:3 Flash:37385:3 FocalLength:37386:5 SubjectArea:37396:3 MakerNote:37500:7 UserComment:37510:7 SubSecTime:37520:2 SubSecTimeOriginal:37521:2 SubSecTimeDigitized:37522:2 "
            + "FlashpixVersion:40960:7 ColorSpace:40961:3 PixelXDimension:40962:3:4 PixelYDimension:40963:3:4 RelatedSoundFile:40964:2 InteroperabilityIFDPointer:40965:4 FlashEnergy:41483:5 "
            + "SpatialFrequencyResponse:41484:7 FocalPlaneXResolution:41486:5 FocalPlaneYResolution:41487:5 FocalPlaneResolutionUnit:41488:3 SubjectLocation:41492:3 ExposureIndex:41493:5 "
            + "SensingMethod:41495:3 FileSource:41728:7 SceneType:41729:7 CFAPattern:41730:7 CustomRendered:41985:3 ExposureMode:41986:3 WhiteBalance:41987:3 DigitalZoomRatio:41988:5 "
            + "FocalLengthIn35mmFilm:41989:3 SceneCaptureType:41990:3 GainControl:41991:3 Contrast:41992:3 Saturation:41993:3 Sharpness:41994:3 DeviceSettingDescription:41995:7 "
            + "SubjectDistanceRange:41996:3 ImageUniqueID:42016:2 DNGVersion:50706:1 DefaultCropSize:50720:3:4",
        "GPSVersionID:0:1 GPSLatitudeRef:1:2 GPSLatitude:2:5 GPSLongitudeRef:3:2 GPSLongitude:4:5 GPSAltitudeRef:5:1 GPSAltitude:6:5 GPSTimeStamp:7:5 GPSSatellites:8:2 GPSStatus:9:2 "
            + "GPSMeasureMode:10:2 GPSDOP:11:5 GPSSpeedRef:12:2 GPSSpeed:13:5 GPSTrackRef:14:2 GPSTrack:15:5 GPSImgDirectionRef:16:2 GPSImgDirection:17:5 GPSMapDatum:18:2 GPSDestLatitudeRef:19:2 "
            + "GPSDestLatitude:20:5 GPSDestLongitudeRef:21:2 GPSDestLongitude:22:5 GPSDestBearingRef:23:2 GPSDestBearing:24:5 GPSDestDistanceRef:25:2 GPSDestDistance:26:5 GPSProcessingMethod:27:7 "
            + "GPSAreaInformation:28:7 GPSDateStamp:29:2 GPSDifferential:30:3",
        "InteroperabilityIndex:1:2",
        "NewSubfileType:254:4 SubfileType:255:4 ThumbnailImageWidth:256:3:4 ThumbnailImageLength:257:3:4 BitsPerSample:258:3 Compression:259:3 PhotometricInterpretation:262:3 "
            + "ImageDescription:270:2 Make:271:2 Model:272:2 StripOffsets:273:3:4 ThumbnailOrientation:274:3 SamplesPerPixel:277:3 RowsPerStrip:278:3:4 StripByteCounts:279:3:4 XResolution:282:5 "
            + "YResolution:283:5 PlanarConfiguration:284:3 ResolutionUnit:296:3 TransferFunction:301:3 Software:305:2 DateTime:306:2 Artist:315:2 WhitePoint:318:5 PrimaryChromaticities:319:5 "
            + "SubIFDPointer:330:4 JPEGInterchangeFormat:513:4 JPEGInterchangeFormatLength:514:4 YCbCrCoefficients:529:5 YCbCrSubSampling:530:3 YCbCrPositioning:531:3 ReferenceBlackWhite:532:5 "
            + "Copyright:33432:2 ExifIFDPointer:34665:4 GPSInfoIFDPointer:34853:4 DNGVersion:50706:1 DefaultCropSize:50720:3:4"
    };
    private static final class Tag {
        final String name;
        final int number, first, second;
        Tag(String s) { final String[] p = s.split(":"); name = p[0]; number = Integer.parseInt(p[1]); first = Integer.parseInt(p[2]); second = p.length > 3 ? Integer.parseInt(p[3]) : -1; }
    }
    private static final ArrayList<HashMap<Integer, Tag>> BY_NUMBER = new ArrayList<>();
    private static final ArrayList<HashMap<String, Tag>> BY_NAME = new ArrayList<>();
    static {
        for (String group : NAMED) {
            final HashMap<Integer, Tag> n = new HashMap<>();
            final HashMap<String, Tag> s = new HashMap<>();
            for (String t : group.split(" ")) { final Tag g = new Tag(t); n.put(g.number, g); s.put(g.name, g); }
            BY_NUMBER.add(n);
            BY_NAME.add(s);
        }
    }
    /* (Fractions in the file, plain numbers to apps that have asked since before there were any.) */
    private static final HashSet<String> AS_BEFORE = new HashSet<>(Arrays.asList(TAG_F_NUMBER, TAG_DIGITAL_ZOOM_RATIO, TAG_EXPOSURE_TIME, TAG_SUBJECT_DISTANCE, TAG_GPS_TIMESTAMP));
    private static final Charset ASCII = StandardCharsets.US_ASCII;

    private static final class Value {
        final int form, count;
        final byte[] bytes;
        final long at; // where it is in the file, -1 for one that was set
        Value(int form, int count, long at, byte[] bytes) { this.form = form; this.count = count; this.at = at; this.bytes = bytes; }
        /* (A fraction is two of the numbers.) */
        static Value of(int form, ByteOrder order, long... v) {
            final ByteBuffer b = ByteBuffer.allocate(form == URATIONAL || form == SRATIONAL ? 4 * v.length : SIZES[form] * v.length).order(order);
            for (long n : v) if (SIZES[form] == 2) b.putShort((short) n); else b.putInt((int) n);
            return new Value(form, b.capacity() / SIZES[form], -1, b.array());
        }
        static Value text(String s) { final byte[] b = (s + '\0').getBytes(ASCII); return new Value(STRING, b.length, -1, b); }
        static Value bytes(String s) { final byte[] b = s.length() == 1 && (s.charAt(0) == '0' || s.charAt(0) == '1') ? new byte[] { (byte) (s.charAt(0) - '0') } : s.getBytes(ASCII); return new Value(BYTE, b.length, -1, b); }
        static Value doubles(ByteOrder order, double... v) { final ByteBuffer b = ByteBuffer.allocate(8 * v.length).order(order); for (double d : v) b.putDouble(d); return new Value(DOUBLE, v.length, -1, b.array()); }
        boolean words() { return form == BYTE || form == SBYTE || form == STRING || form == UNDEFINED; }
        private long number(int i, ByteOrder o) {
            final ByteBuffer b = ByteBuffer.wrap(bytes).order(o);
            switch (form) {
            case USHORT: return b.getShort(2 * i) & 0xFFFF;
            case SSHORT: return b.getShort(2 * i);
            case ULONG: case URATIONAL: return b.getInt(4 * i) & 0xFFFFFFFFL;
            default: return b.getInt(4 * i);
            }
        }
        private double point(int i, ByteOrder o) { final ByteBuffer b = ByteBuffer.wrap(bytes).order(o); return form == SINGLE ? b.getFloat(4 * i) : b.getDouble(8 * i); }
        String string(ByteOrder o) {
            final StringBuilder s = new StringBuilder();
            switch (form) {
            case BYTE: case SBYTE: return bytes.length == 1 && bytes[0] >= 0 && bytes[0] <= 1 ? String.valueOf((char) (bytes[0] + '0')) : new String(bytes, ASCII);
            case STRING: case UNDEFINED: {
                final byte[] led = "ASCII\0\0\0".getBytes(ASCII);
                int i = bytes.length >= 8 && Arrays.equals(led, Arrays.copyOf(bytes, 8)) ? 8 : 0;
                for (; i < bytes.length && bytes[i] != 0; i++) s.append(bytes[i] >= 32 ? (char) bytes[i] : '?');
                return s.toString();
            }
            case SINGLE: case DOUBLE: for (int i = 0; i < count; i++) s.append(i > 0 ? "," : "").append(point(i, o)); return s.toString();
            case URATIONAL: case SRATIONAL: for (int i = 0; i < count; i++) s.append(i > 0 ? "," : "").append(number(2 * i, o)).append('/').append(number(2 * i + 1, o)); return s.toString();
            default: for (int i = 0; i < count; i++) s.append(i > 0 ? "," : "").append(number(i, o)); return s.toString();
            }
        }
        double real(ByteOrder o) {
            if (words()) return Double.parseDouble(string(o));
            if (count != 1) throw new NumberFormatException("There are more than one component");
            return form == SINGLE || form == DOUBLE ? point(0, o) : form == URATIONAL || form == SRATIONAL ? number(0, o) / (double) number(1, o) : number(0, o);
        }
        int whole(ByteOrder o) {
            if (words()) return Integer.parseInt(string(o));
            if (form == SINGLE || form == DOUBLE || form == URATIONAL || form == SRATIONAL) throw new NumberFormatException("Couldn't find a integer value");
            if (count != 1) throw new NumberFormatException("There are more than one component");
            return (int) number(0, o);
        }
    }

    private static final int UNKNOWN = 0, JPEG = 1, PNG = 2, WEBP = 3, OTHER = 4;
    @SuppressWarnings("unchecked")
    private final HashMap<String, Value>[] mAttributes = new HashMap[GROUPS];
    private ByteOrder mOrder = ByteOrder.BIG_ENDIAN;
    private final String mPath;
    private FileDescriptor mFile;
    private int mKind;
    private boolean mStream, mModified, mXmpApart;
    private final HashSet<Long> mSeen = new HashSet<>();
    private boolean mHasThumb, mThumbTorn;
    private int mThumbForm, mThumbSize;
    private long mThumbAt = -1;
    private byte[] mThumb;

    { for (int i = 0; i < GROUPS; i++) mAttributes[i] = new HashMap<>(); }
    private static boolean seekable(FileDescriptor fd) { try { new FileInputStream(fd).getChannel().position(); return true; } catch (IOException e) { return false; } }
    private static <T> T given(T t, String what) { if (t == null) throw new NullPointerException(what + " cannot be null"); return t; }
    public ExifInterface(File file) throws IOException { this(given(file, "file").getAbsolutePath()); }
    public ExifInterface(String filename) throws IOException {
        mPath = given(filename, "filename");
        try (Bytes in = Bytes.of(filename)) { load(in, false); }
    }
    public ExifInterface(FileDescriptor fd) throws IOException {
        given(fd, "fileDescriptor");
        mPath = null;
        if (seekable(fd)) mFile = fd;
        try (Bytes in = mFile != null ? Bytes.of(fd, 0, -1) : Bytes.of(new FileInputStream(fd))) { load(in, false); }
    }
    public ExifInterface(InputStream in) throws IOException { this(in, STREAM_TYPE_FULL_IMAGE_DATA); }
    public ExifInterface(InputStream in, int streamType) throws IOException {
        given(in, "inputStream");
        mPath = null;
        /* (The file is read as far as is needed; the stream stays the app's to close.) */
        if (streamType != STREAM_TYPE_EXIF_DATA_ONLY && in instanceof FileInputStream && seekable(((FileInputStream) in).getFD())) mFile = ((FileInputStream) in).getFD(); else mStream = true;
        final Bytes b = mStream ? Bytes.of(in) : Bytes.of(mFile, ((FileInputStream) in).getChannel().position(), -1);
        try { load(b, streamType == STREAM_TYPE_EXIF_DATA_ONLY); } finally { if (!mStream) b.close(); }
    }
    private void load(Bytes in, boolean exifOnly) {
        try {
            if (exifOnly) { if (!in.is(0, "Exif\0\0")) { Log.w(TAG, "Given data does not follow the structure of an Exif-only data."); return; } mKind = OTHER; tiff(in, 6, PRIMARY); }
            else if (in.is(0, "\u00FF\u00D8\u00FF")) { mKind = JPEG; jpeg(in, 0); }
            else if (in.is(0, "\u0089PNG\r\n\u001A\n")) { mKind = PNG; for (long at = 8; !in.is(at + 4, "IEND"); at += 12 + in.u32(at)) if (in.is(at + 4, "eXIf")) { tiff(in, at + 8, PRIMARY); break; } }
            else if (in.is(0, "RIFF") && in.is(8, "WEBP")) { mKind = WEBP; for (long at = 12, end = 8 + in.le32(4); at + 8 <= end; at += 8 + (in.le32(at + 4) + 1 & ~1L)) if (in.is(at, "EXIF")) { tiff(in, at + (in.is(at + 8, "Exif\0\0") ? 14 : 8), PRIMARY); break; } }
            else if (in.is(4, "ftyp") && (in.is(8, "hei") || in.is(8, "hev") || in.is(8, "mif1") || in.is(8, "msf1") || in.is(8, "avi"))) { mKind = OTHER; heif(in); }
            else if (in.is(0, "FUJIFILMCCD-RAW")) { mKind = OTHER; jpeg(in, in.u32(84)); }
            else if (in.is(0, "II") || in.is(0, "MM")) { mKind = OTHER; tiff(in, 0, PRIMARY); }
            else Log.w(TAG, "Invalid image: ExifInterface got an unsupported image format file (ExifInterface supports JPEG and some RAW image formats only) or a corrupted JPEG file to ExifInterface.");
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "Invalid image: ExifInterface got an unsupported or corrupted image file", e);
        } finally {
            /* (What apps have found there since the beginning, whatever the file says.) */
            final HashMap<String, Value> p = mAttributes[PRIMARY];
            final String taken = getAttribute(TAG_DATETIME_ORIGINAL);
            if (taken != null && getAttribute(TAG_DATETIME) == null) p.put(TAG_DATETIME, Value.text(taken));
            if (getAttribute(TAG_IMAGE_WIDTH) == null) p.put(TAG_IMAGE_WIDTH, Value.of(ULONG, mOrder, 0));
            if (getAttribute(TAG_IMAGE_LENGTH) == null) p.put(TAG_IMAGE_LENGTH, Value.of(ULONG, mOrder, 0));
            if (getAttribute(TAG_ORIENTATION) == null) p.put(TAG_ORIENTATION, Value.of(USHORT, mOrder, 0));
            if (getAttribute(TAG_LIGHT_SOURCE) == null) mAttributes[EXIF].put(TAG_LIGHT_SOURCE, Value.of(ULONG, mOrder, 0));
        }
    }

    // ---- the files
    private void jpeg(Bytes in, long at) throws IOException {
        for (at += 2;;) {
            if (in.u8(at) != 0xFF) throw new IOException("Invalid marker:" + Integer.toHexString(in.u8(at)));
            while (in.u8(at + 1) == 0xFF) at++;
            final int m = in.u8(at + 1);
            if (m == 0xD9 || m == 0xDA) return;
            final long d = at + 4;
            final int n = in.u16(at + 2) - 2;
            if (n < 0) throw new IOException("Invalid length");
            if (m == 0xE1) {
                if (in.is(d, "Exif\0\0")) { try { tiff(in, d + 6, PRIMARY); } catch (IOException | RuntimeException e) { Log.w(TAG, "a picture's Exif part is broken", e); } }
                else if (in.is(d, "http://ns.adobe.com/xap/1.0/\0")) { if (!mAttributes[PRIMARY].containsKey(TAG_XMP)) { mAttributes[PRIMARY].put(TAG_XMP, new Value(BYTE, n - 29, d + 29, in.take(d + 29, n - 29))); mXmpApart = true; } }
            } else if (m == 0xFE) {
                if (getAttribute(TAG_USER_COMMENT) == null) mAttributes[EXIF].put(TAG_USER_COMMENT, Value.text(new String(in.take(d, n), ASCII)));
            } else if (m >= 0xC0 && m <= 0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC) {
                mAttributes[PRIMARY].put(TAG_IMAGE_LENGTH, Value.of(ULONG, mOrder, in.u16(d + 1)));
                mAttributes[PRIMARY].put(TAG_IMAGE_WIDTH, Value.of(ULONG, mOrder, in.u16(d + 3)));
            }
            at = d + n;
        }
    }
    private int two(Bytes in, long at) throws IOException { return mOrder == ByteOrder.BIG_ENDIAN ? in.u16(at) : in.le16(at); }
    private long four(Bytes in, long at) throws IOException { return mOrder == ByteOrder.BIG_ENDIAN ? in.u32(at) : in.le32(at); }
    private void tiff(Bytes in, long base, int group) throws IOException {
        mOrder = in.is(base, "II") ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN;
        final int code = two(in, base + 2);
        if (code != 42 && code != 0x4F52 && code != 0x5352 && code != 0x55) throw new IOException("Invalid start code: " + Integer.toHexString(code));
        mSeen.clear();
        group(in, base, base + four(in, base + 4), group);
        thumbnail(in, base);
    }
    private void group(Bytes in, long base, long at, int group) throws IOException {
        if (!mSeen.add(at)) return;
        final int n = two(in, at);
        for (int i = 0; i < n; i++) {
            final long e = at + 2 + 12L * i;
            final int number = two(in, e), form = two(in, e + 2);
            final long count = four(in, e + 4);
            if (form <= 0 || form >= SIZES.length || count < 0 || count > 16 << 20) continue;
            final long size = count * SIZES[form], place = size > 4 ? base + four(in, e + 8) : e + 8;
            final int to = number == EXIF_POINTER ? EXIF : number == GPS_POINTER ? GPS : number == INTEROP_POINTER ? INTEROP : -1;
            if (to >= 0 && group != THUMB) { try { group(in, base, base + four(in, e + 8), to); } catch (IOException x) { Log.w(TAG, "a group of tags is broken", x); } continue; }
            final Tag t = BY_NUMBER.get(group).get(number);
            if (t == null) continue;
            try { mAttributes[group].put(t.name, new Value(form == 13 ? ULONG : form, (int) count, place, in.take(place, size))); } catch (IOException x) { Log.w(TAG, "the value of " + t.name + " is not in the file"); }
        }
        if (group != PRIMARY) return;
        final long next = four(in, at + 2 + 12L * n);
        if (next > 0 && mAttributes[THUMB].isEmpty()) try { group(in, base, base + next, THUMB); } catch (IOException x) { Log.w(TAG, "the thumbnail's tags are broken", x); }
    }
    private void thumbnail(Bytes in, long base) throws IOException {
        final HashMap<String, Value> t = mAttributes[THUMB];
        final Value form = t.get(TAG_COMPRESSION), at = t.get(TAG_JPEG_INTERCHANGE_FORMAT), size = t.get(TAG_JPEG_INTERCHANGE_FORMAT_LENGTH), strips = t.get(TAG_STRIP_OFFSETS), sizes = t.get(TAG_STRIP_BYTE_COUNTS);
        mThumbForm = form != null ? form.whole(mOrder) : 6;
        final byte[] b;
        if (at != null && size != null && (mThumbForm == 6 || mThumbForm == 7)) {
            mThumbAt = base + at.whole(mOrder);
            b = size.whole(mOrder) > 0 ? in.take(mThumbAt, size.whole(mOrder)) : null;
        } else if (strips != null && sizes != null && mThumbForm == 1 && strips.count == sizes.count) {
            final ByteArrayOutputStream o = new ByteArrayOutputStream();
            mThumbAt = base + strips.number(0, mOrder);
            for (int i = 0; i < strips.count; i++) { if (base + strips.number(i, mOrder) != mThumbAt + o.size()) mThumbTorn = true; o.write(in.take(base + strips.number(i, mOrder), sizes.number(i, mOrder))); }
            b = o.toByteArray();
        } else return;
        if (b == null || b.length == 0) return;
        mHasThumb = true;
        mThumbSize = b.length;
        /* (Kept in memory only where it cannot be read again.) */
        if (mStream || mThumbTorn) mThumb = b;
    }
    /* HEIF: an item of the file is its Exif part; the picture's size and turn are among the items' properties. */
    private interface Each { void box(int type, long at, long end) throws IOException; }
    private static void boxes(Bytes in, long at, long end, Each to) throws IOException {
        while (at + 8 <= end) {
            long size = in.u32(at), head = 8;
            final int type = in.s32(at + 4);
            if (size == 1) { size = in.s64(at + 8); head = 16; } else if (size == 0) size = end - at;
            if (size < head) return;
            to.box(type, at + head, Math.min(end, at + size));
            at += size;
        }
    }
    private static int id(String s) { return s.charAt(0) << 24 | s.charAt(1) << 16 | s.charAt(2) << 8 | s.charAt(3); }
    private static long sized(Bytes in, long at, int n) throws IOException { return n == 0 ? 0 : n == 4 ? in.u32(at) : n == 8 ? in.s64(at) : 0; }
    private void heif(Bytes in) throws IOException {
        final long[] item = { -1, -1 }, size = { 0, 0, -1 };
        long at = 0;
        while (!in.is(at + 4, "meta")) at += Math.max(8, in.u32(at));
        final long meta = at + 12, end = at + in.u32(at);
        boxes(in, meta, end, (type, a, e) -> {
            if (type == id("iinf")) boxes(in, a + (in.u8(a) == 0 ? 6 : 8), e, (t, b, f) -> { if (t == id("infe") && in.u8(b) >= 2) { final int wide = in.u8(b) == 2 ? 2 : 4; if (in.is(b + 6 + wide, "Exif")) item[0] = wide == 2 ? in.u16(b + 4) : in.u32(b + 4); } });
            else if (type == id("iprp")) boxes(in, a, e, (t, b, f) -> { if (t == id("ipco")) boxes(in, b, f, (p, c, g) -> {
                if (p == id("ispe") && in.u32(c + 4) * in.u32(c + 8) > size[0] * size[1]) { size[0] = in.u32(c + 4); size[1] = in.u32(c + 8); }
                else if (p == id("irot") && size[2] < 0) size[2] = in.u8(c) & 3;
            }); });
        });
        if (item[0] >= 0) boxes(in, meta, end, (type, a, e) -> {
            if (type != id("iloc")) return;
            final int v = in.u8(a), o = in.u8(a + 4) >> 4, l = in.u8(a + 4) & 15, base = in.u8(a + 5) >> 4, index = v > 0 ? in.u8(a + 5) & 15 : 0;
            long p = a + 6;
            final long n = v < 2 ? in.u16(p) : in.u32(p);
            p += v < 2 ? 2 : 4;
            for (long i = 0; i < n && p < e; i++) {
                final long number = v < 2 ? in.u16(p) : in.u32(p);
                p += v < 2 ? 2 : 4;
                final int how = v > 0 ? in.u16(p) & 15 : 0;
                if (v > 0) p += 2;
                p += 2;
                final long from = sized(in, p, base);
                p += base;
                final int parts = in.u16(p);
                p += 2;
                if (number == item[0] && parts > 0 && how == 0) item[1] = from + sized(in, p + index, o);
                p += (long) parts * (index + o + l);
            }
        });
        if (item[1] >= 0) tiff(in, item[1] + 4 + in.u32(item[1]), PRIMARY);
        if (size[0] > 0) { mAttributes[PRIMARY].put(TAG_IMAGE_WIDTH, Value.of(ULONG, mOrder, size[0])); mAttributes[PRIMARY].put(TAG_IMAGE_LENGTH, Value.of(ULONG, mOrder, size[1])); }
        /* (Turned to the left by so many quarters.) */
        mAttributes[PRIMARY].put(TAG_ORIENTATION, Value.of(USHORT, mOrder, size[2] == 1 ? ORIENTATION_ROTATE_270 : size[2] == 2 ? ORIENTATION_ROTATE_180 : size[2] == 3 ? ORIENTATION_ROTATE_90 : ORIENTATION_NORMAL));
    }

    // ---- asked for
    private Value value(String tag) {
        if (tag == null) throw new NullPointerException("tag shouldn't be null");
        for (HashMap<String, Value> g : mAttributes) { final Value v = g.get(tag); if (v != null) return v; }
        return null;
    }
    public boolean hasAttribute(String tag) { return value(tag) != null; }
    public String getAttribute(String tag) {
        final Value v = value(tag);
        if (v == null) return null;
        if (!AS_BEFORE.contains(tag)) return v.string(mOrder);
        if (tag.equals(TAG_GPS_TIMESTAMP)) {
            if (v.form != URATIONAL && v.form != SRATIONAL || v.count != 3) return null;
            final int[] t = new int[3];
            for (int i = 0; i < 3; i++) t[i] = (int) ((float) v.number(2 * i, mOrder) / v.number(2 * i + 1, mOrder));
            return String.format("%02d:%02d:%02d", t[0], t[1], t[2]);
        }
        try { return Double.toString(v.real(mOrder)); } catch (NumberFormatException e) { return null; }
    }
    public int getAttributeInt(String tag, int defaultValue) { final Value v = value(tag); if (v == null) return defaultValue; try { return v.whole(mOrder); } catch (NumberFormatException e) { return defaultValue; } }
    public double getAttributeDouble(String tag, double defaultValue) { final Value v = value(tag); if (v == null) return defaultValue; try { return v.real(mOrder); } catch (NumberFormatException e) { return defaultValue; } }
    public byte[] getAttributeBytes(String tag) { final Value v = value(tag); return v != null ? v.bytes : null; }
    private void asItWas() { if (mModified) throw new IllegalStateException("The underlying file has been modified since being parsed"); }
    public long[] getAttributeRange(String tag) { if (tag == null) throw new NullPointerException("tag shouldn't be null"); asItWas(); final Value v = value(tag); return v != null ? new long[] { v.at, v.bytes.length } : null; }
    public boolean getLatLong(float[] output) {
        final String lat = getAttribute(TAG_GPS_LATITUDE), north = getAttribute(TAG_GPS_LATITUDE_REF), lng = getAttribute(TAG_GPS_LONGITUDE), east = getAttribute(TAG_GPS_LONGITUDE_REF);
        if (lat == null || north == null || lng == null || east == null) return false;
        try { output[0] = convertRationalLatLonToFloat(lat, north); output[1] = convertRationalLatLonToFloat(lng, east); return true; } catch (IllegalArgumentException e) { return false; }
    }
    public static float convertRationalLatLonToFloat(String rational, String ref) {
        try {
            final String[] parts = rational.split(",");
            double all = 0;
            for (int i = 0, by = 1; i < 3; i++, by *= 60) { final String[] n = parts[i].split("/"); all += Double.parseDouble(n[0].trim()) / Double.parseDouble(n[1].trim()) / by; }
            return (float) (ref.equals("S") || ref.equals("W") ? -all : all);
        } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) {
            throw new IllegalArgumentException();
        }
    }
    public double getAltitude(double defaultValue) { final double a = getAttributeDouble(TAG_GPS_ALTITUDE, -1); final int ref = getAttributeInt(TAG_GPS_ALTITUDE_REF, -1); return a >= 0 && ref >= 0 ? a * (ref == 1 ? -1 : 1) : defaultValue; }
    private static final Pattern SOME = Pattern.compile(".*[1-9].*"), TIME = Pattern.compile("^([0-9][0-9]):([0-9][0-9]):([0-9][0-9])$");
    private static java.util.Date date(String s, String form) {
        final java.text.SimpleDateFormat f = new java.text.SimpleDateFormat(form, Locale.US);
        f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        return f.parse(s, new java.text.ParsePosition(0));
    }
    private static long time(String when, String part, String zone) {
        if (when == null || !SOME.matcher(when).matches()) return -1;
        try {
            final java.util.Date d = zone != null ? date(when + " " + zone, "yyyy:MM:dd HH:mm:ss XXX") : date(when, "yyyy:MM:dd HH:mm:ss");
            if (d == null) return -1;
            long ms = d.getTime();
            if (part != null) try { long sub = Long.parseLong(part); while (sub > 1000) sub /= 10; ms += sub; } catch (NumberFormatException e) {}
            return ms;
        } catch (IllegalArgumentException e) {
            return -1;
        }
    }
    public long getDateTime() { return time(getAttribute(TAG_DATETIME), getAttribute(TAG_SUBSEC_TIME), getAttribute(TAG_OFFSET_TIME)); }
    public long getDateTimeDigitized() { return time(getAttribute(TAG_DATETIME_DIGITIZED), getAttribute(TAG_SUBSEC_TIME_DIGITIZED), getAttribute(TAG_OFFSET_TIME_DIGITIZED)); }
    public long getDateTimeOriginal() { return time(getAttribute(TAG_DATETIME_ORIGINAL), getAttribute(TAG_SUBSEC_TIME_ORIGINAL), getAttribute(TAG_OFFSET_TIME_ORIGINAL)); }
    public long getGpsDateTime() {
        final String day = getAttribute(TAG_GPS_DATESTAMP), hour = getAttribute(TAG_GPS_TIMESTAMP);
        if (day == null || hour == null || !SOME.matcher(day).matches() && !SOME.matcher(hour).matches()) return -1;
        try { final java.util.Date d = date(day + ' ' + hour, "yyyy:MM:dd HH:mm:ss"); return d != null ? d.getTime() : -1; } catch (IllegalArgumentException e) { return -1; }
    }

    public boolean hasThumbnail() { return mHasThumb; }
    public boolean isThumbnailCompressed() { return mHasThumb && (mThumbForm == 6 || mThumbForm == 7); }
    public byte[] getThumbnail() { return isThumbnailCompressed() ? getThumbnailBytes() : null; }
    public byte[] getThumbnailBytes() {
        if (!mHasThumb) return null;
        if (mThumb != null) return mThumb;
        try (Bytes in = mPath != null ? Bytes.of(mPath) : Bytes.of(mFile, 0, -1)) { return mThumb = in.take(mThumbAt, mThumbSize); } catch (IOException e) { Log.d(TAG, "Encountered exception while getting thumbnail", e); return null; }
    }
    public Bitmap getThumbnailBitmap() {
        final byte[] b = getThumbnailBytes();
        if (b == null) return null;
        if (mThumbForm != 1) return BitmapFactory.decodeByteArray(b, 0, b.length);
        final Value h = mAttributes[THUMB].get(TAG_THUMBNAIL_IMAGE_LENGTH), w = mAttributes[THUMB].get(TAG_THUMBNAIL_IMAGE_WIDTH);
        if (h == null || w == null) return null;
        final int[] c = new int[b.length / 3];
        for (int i = 0; i < c.length; i++) c[i] = 0xFF000000 | (b[3 * i] & 0xFF) << 16 | (b[3 * i + 1] & 0xFF) << 8 | b[3 * i + 2] & 0xFF;
        return Bitmap.createBitmap(c, w.whole(mOrder), h.whole(mOrder), Bitmap.Config.ARGB_8888);
    }
    public long[] getThumbnailRange() { asItWas(); return mHasThumb && !mThumbTorn ? new long[] { mThumbAt, mThumbSize } : null; }
    private static final HashSet<String> KINDS = new HashSet<>(Arrays.asList("image/jpeg", "image/x-adobe-dng", "image/x-canon-cr2", "image/x-nikon-nef", "image/x-nikon-nrw", "image/x-sony-arw", "image/x-panasonic-rw2", "image/x-olympus-orf", "image/x-pentax-pef",
        "image/x-samsung-srw", "image/x-fuji-raf", "image/heic", "image/heif", "image/png", "image/webp"));
    public static boolean isSupportedMimeType(String mimeType) { return KINDS.contains(given(mimeType, "mimeType").toLowerCase(Locale.ROOT)); }

    // ---- set
    /* Which forms a text could be a value of. */
    private static int[] forms(String s) {
        if (s.contains(",")) {
            final String[] all = s.split(",");
            int[] f = forms(all[0]);
            if (f[0] == STRING) return f;
            for (int i = 1; i < all.length; i++) {
                final int[] g = forms(all[i]);
                final int first = g[0] == f[0] || g[1] == f[0] ? f[0] : -1, second = f[1] != -1 && (g[0] == f[1] || g[1] == f[1]) ? f[1] : -1;
                if (first == -1 && second == -1) return new int[] { STRING, -1 };
                if (first == -1) f = new int[] { second, -1 }; else if (second == -1) f = new int[] { first, -1 };
            }
            return f;
        }
        if (s.contains("/")) {
            final String[] n = s.split("/");
            if (n.length == 2) try {
                final long a = (long) Double.parseDouble(n[0]), b = (long) Double.parseDouble(n[1]);
                return a < 0 || b < 0 ? new int[] { SRATIONAL, -1 } : a > Integer.MAX_VALUE || b > Integer.MAX_VALUE ? new int[] { URATIONAL, -1 } : new int[] { SRATIONAL, URATIONAL };
            } catch (NumberFormatException e) {}
            return new int[] { STRING, -1 };
        }
        try { final long v = Long.parseLong(s); return v >= 0 && v <= 65535 ? new int[] { USHORT, ULONG } : new int[] { v < 0 ? SLONG : ULONG, -1 }; } catch (NumberFormatException e) {}
        try { Double.parseDouble(s); return new int[] { DOUBLE, -1 }; } catch (NumberFormatException e) {}
        return new int[] { STRING, -1 };
    }
    public void setAttribute(String tag, String value) {
        if (tag == null) throw new NullPointerException("tag shouldn't be null");
        if (value != null && AS_BEFORE.contains(tag)) {
            if (tag.equals(TAG_GPS_TIMESTAMP)) {
                final Matcher m = TIME.matcher(value);
                if (!m.find()) { Log.w(TAG, "Invalid value for " + tag + " : " + value); return; }
                value = Integer.parseInt(m.group(1)) + "/1," + Integer.parseInt(m.group(2)) + "/1," + Integer.parseInt(m.group(3)) + "/1";
            } else try { value = (long) (Double.parseDouble(value) * 10000L) + "/10000"; } catch (NumberFormatException e) { Log.w(TAG, "Invalid value for " + tag + " : " + value); return; }
        }
        for (int g = 0; g < GROUPS; g++) {
            final Tag t = g == THUMB && !mHasThumb ? null : BY_NAME.get(g).get(tag);
            if (t == null) continue;
            if (value == null) { mAttributes[g].remove(tag); continue; }
            final int[] f = forms(value);
            final int form = t.first == f[0] || t.first == f[1] ? t.first : t.second != -1 && (t.second == f[0] || t.second == f[1]) ? t.second : t.first == BYTE || t.first == UNDEFINED || t.first == STRING ? t.first : 0;
            if (form == 0) { Log.w(TAG, "Given tag (" + tag + ") value didn't match with one of expected formats"); continue; }
            final Value v;
            if (form == BYTE) v = Value.bytes(value);
            else if (form == STRING || form == UNDEFINED) v = Value.text(value);
            else {
                final String[] all = value.split(",");
                final boolean fractions = form == URATIONAL || form == SRATIONAL;
                final long[] n = new long[fractions ? 2 * all.length : all.length];
                final double[] d = new double[all.length];
                for (int i = 0; i < all.length; i++)
                    if (fractions) { final String[] p = all[i].split("/"); n[2 * i] = (long) Double.parseDouble(p[0]); n[2 * i + 1] = (long) Double.parseDouble(p[1]); } else if (form == DOUBLE) d[i] = Double.parseDouble(all[i]); else n[i] = Long.parseLong(all[i]);
                v = form == DOUBLE ? Value.doubles(mOrder, d) : Value.of(form, mOrder, n);
            }
            mAttributes[g].put(tag, v);
        }
    }

    // ---- written
    public void saveAttributes() throws IOException {
        if (mKind != JPEG && mKind != PNG && mKind != WEBP) throw new IOException("ExifInterface only supports saving attributes for JPEG, PNG, and WebP formats.");
        if (mStream || mFile == null && mPath == null) throw new IOException("ExifInterface does not support saving attributes for the current input.");
        if (mHasThumb && mThumbTorn) throw new IOException("ExifInterface does not support saving attributes when the image file has non-consecutive thumbnail strips");
        mModified = true;
        final byte[] thumb = getThumbnailBytes(), was;
        try (Bytes in = mPath != null ? Bytes.of(mPath) : Bytes.of(mFile, 0, -1)) { was = in.take(0, in.size()); }
        final byte[] now;
        try { now = mKind == JPEG ? intoJpeg(was, thumb) : mKind == PNG ? intoPng(was, thumb) : intoWebp(was, thumb); } catch (RuntimeException e) { throw new IOException("Failed to save new file", e); }
        if (mPath != null) {
            /* (The new one stands before the old one goes.) */
            final File to = new File(mPath), next = new File(mPath + ".exif");
            boolean stands = false;
            try (FileOutputStream o = new FileOutputStream(next)) { o.write(now); o.getFD().sync(); stands = true; } catch (IOException e) {}
            if (!stands || !next.renameTo(to)) { next.delete(); try (FileOutputStream o = new FileOutputStream(to)) { o.write(now); } }
        } else {
            final java.nio.channels.FileChannel o = new FileOutputStream(mFile).getChannel();
            o.position(0);
            for (final ByteBuffer b = ByteBuffer.wrap(now); b.hasRemaining();) o.write(b);
            o.truncate(now.length);
        }
        mThumb = null;
        /* (Where the thumbnail is now.) */
        if (mHasThumb) for (int i = now.length - thumb.length; i >= 0; i--) if (now[i] == thumb[0] && now[i + thumb.length - 1] == thumb[thumb.length - 1] && Arrays.equals(thumb, Arrays.copyOfRange(now, i, i + thumb.length))) { mThumbAt = i; break; }
    }
    /** The Exif part anew: TIFF's head; the groups, their entries by number with the pointers to one another, what is longer than four bytes behind each; the thumbnail. */
    private byte[] part(byte[] thumb) {
        final ArrayList<java.util.TreeMap<Integer, Value>> all = new ArrayList<>();
        for (int g = 0; g < GROUPS; g++) {
            final java.util.TreeMap<Integer, Value> m = new java.util.TreeMap<>();
            for (java.util.Map.Entry<String, Value> e : mAttributes[g].entrySet()) { final Tag t = BY_NAME.get(g).get(e.getKey()); if (t != null && !(mXmpApart && t.name.equals(TAG_XMP))) m.put(t.number, e.getValue()); }
            all.add(m);
        }
        final boolean strips = mHasThumb && !isThumbnailCompressed(), wide = mOrder == ByteOrder.BIG_ENDIAN;
        final Value blank = Value.of(ULONG, mOrder, 0);
        if (!all.get(INTEROP).isEmpty()) all.get(EXIF).put(INTEROP_POINTER, blank);
        if (!all.get(EXIF).isEmpty()) all.get(PRIMARY).put(EXIF_POINTER, blank);
        if (!all.get(GPS).isEmpty()) all.get(PRIMARY).put(GPS_POINTER, blank);
        if (thumb == null) all.get(THUMB).clear();
        else if (strips) { all.get(THUMB).put(273, blank); all.get(THUMB).put(279, Value.of(ULONG, mOrder, thumb.length)); }
        else { all.get(THUMB).put(513, blank); all.get(THUMB).put(514, Value.of(ULONG, mOrder, thumb.length)); }
        final int[] at = new int[GROUPS + 1];
        int end = 8;
        for (int g = 0; g < GROUPS; g++) {
            at[g] = end;
            if (g != PRIMARY && all.get(g).isEmpty()) continue;
            end += 6 + 12 * all.get(g).size();
            for (Value v : all.get(g).values()) if (v.bytes.length > 4) end += v.bytes.length + 1 & ~1;
        }
        at[GROUPS] = end;
        if (!all.get(INTEROP).isEmpty()) all.get(EXIF).put(INTEROP_POINTER, Value.of(ULONG, mOrder, at[INTEROP]));
        if (!all.get(EXIF).isEmpty()) all.get(PRIMARY).put(EXIF_POINTER, Value.of(ULONG, mOrder, at[EXIF]));
        if (!all.get(GPS).isEmpty()) all.get(PRIMARY).put(GPS_POINTER, Value.of(ULONG, mOrder, at[GPS]));
        if (thumb != null) all.get(THUMB).put(strips ? 273 : 513, Value.of(ULONG, mOrder, end));
        final ByteBuffer b = ByteBuffer.allocate(end + (thumb != null ? thumb.length : 0)).order(mOrder);
        b.put((byte) (wide ? 'M' : 'I')).put((byte) (wide ? 'M' : 'I')).putShort((short) 42).putInt(8);
        for (int g = 0; g < GROUPS; g++) {
            if (g != PRIMARY && all.get(g).isEmpty()) continue;
            b.position(at[g]);
            b.putShort((short) all.get(g).size());
            int behind = at[g] + 6 + 12 * all.get(g).size();
            for (java.util.Map.Entry<Integer, Value> e : all.get(g).entrySet()) {
                final Value v = e.getValue();
                b.putShort((short) (int) e.getKey()).putShort((short) v.form).putInt(v.count);
                if (v.bytes.length <= 4) { b.put(v.bytes); for (int i = v.bytes.length; i < 4; i++) b.put((byte) 0); continue; }
                b.putInt(behind);
                final ByteBuffer d = b.duplicate();
                d.position(behind);
                d.put(v.bytes);
                behind += v.bytes.length + 1 & ~1;
            }
            b.putInt(g == PRIMARY && thumb != null ? at[THUMB] : 0);
        }
        if (thumb != null) { b.position(end); b.put(thumb); }
        return b.array();
    }
    private static void put(ByteArrayOutputStream to, byte[] b, int at, int n) { to.write(b, at, n); }
    private static void put(ByteArrayOutputStream to, String s) { final byte[] b = s.getBytes(StandardCharsets.ISO_8859_1); to.write(b, 0, b.length); }
    private static void piece(ByteArrayOutputStream to, String led, byte[] b) throws IOException {
        final int n = 2 + led.length() + b.length;
        if (n > 65535) throw new IllegalStateException("Size of exif data (" + n + " bytes) exceeds the max size of a JPEG APP1 segment (65536 bytes)");
        to.write(0xFF);
        to.write(0xE1);
        to.write(n >> 8);
        to.write(n);
        put(to, led);
        to.write(b);
    }
    private byte[] intoJpeg(byte[] was, byte[] thumb) throws IOException {
        final Bytes in = Bytes.of(was);
        final ByteArrayOutputStream o = new ByteArrayOutputStream(was.length + 4096);
        put(o, was, 0, 2);
        piece(o, "Exif\0\0", part(thumb));
        if (mXmpApart && mAttributes[PRIMARY].containsKey(TAG_XMP)) piece(o, "http://ns.adobe.com/xap/1.0/\0", mAttributes[PRIMARY].get(TAG_XMP).bytes);
        int at = 2;
        for (;;) {
            while (in.u8(at) == 0xFF && in.u8(at + 1) == 0xFF) at++;
            final int m = in.u8(at + 1);
            if (in.u8(at) != 0xFF || m == 0xDA || m == 0xD9) break;
            final int n = 2 + in.u16(at + 2);
            if (m != 0xE1 || !in.is(at + 4, "Exif\0\0") && !(mXmpApart && in.is(at + 4, "http://ns.adobe.com/xap/1.0/\0"))) put(o, was, at, n);
            at += n;
        }
        put(o, was, at, was.length - at);
        return o.toByteArray();
    }
    private byte[] intoPng(byte[] was, byte[] thumb) throws IOException {
        final Bytes in = Bytes.of(was);
        final ByteArrayOutputStream o = new ByteArrayOutputStream(was.length + 4096);
        final int head = 20 + (int) in.u32(8);
        put(o, was, 0, head);
        final byte[] p = part(thumb);
        o.write(ByteBuffer.allocate(4).putInt(p.length).array());
        final byte[] named = new byte[4 + p.length];
        System.arraycopy("eXIf".getBytes(ASCII), 0, named, 0, 4);
        System.arraycopy(p, 0, named, 4, p.length);
        o.write(named);
        final java.util.zip.CRC32 sum = new java.util.zip.CRC32();
        sum.update(named, 0, named.length);
        o.write(ByteBuffer.allocate(4).putInt((int) sum.getValue()).array());
        for (int at = head; at + 12 <= was.length;) { final int n = 12 + (int) in.u32(at); if (!in.is(at + 4, "eXIf")) put(o, was, at, Math.min(n, was.length - at)); at += n; }
        return o.toByteArray();
    }
    private static void chunk(ByteArrayOutputStream to, String type, byte[] b) throws IOException { put(to, type); to.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(b.length).array()); to.write(b); if ((b.length & 1) != 0) to.write(0); }
    private byte[] intoWebp(byte[] was, byte[] thumb) throws IOException {
        final Bytes in = Bytes.of(was);
        final ByteArrayOutputStream head = new ByteArrayOutputStream(), rest = new ByteArrayOutputStream(was.length + 4096), last = new ByteArrayOutputStream();
        byte[] whole = null;
        for (int at = 12; at + 8 <= was.length;) {
            final int n = (int) in.le32(at + 4), d = at + 8;
            if (in.is(at, "VP8X")) { whole = Arrays.copyOfRange(was, d, d + n); whole[0] |= 8; }
            else if (in.is(at, "XMP ")) put(last, was, at, Math.min(8 + (n + 1 & ~1), was.length - at));
            else if (!in.is(at, "EXIF")) {
                /* (A plain file has to become one of the wider kind, which says the picture's size and what else there is.) */
                if (whole == null && (in.is(at, "VP8 ") || in.is(at, "VP8L"))) {
                    final boolean plain = in.is(at, "VP8 ");
                    final int v = plain ? 0 : (int) in.le32(d + 1), w = plain ? (in.le16(d + 6) & 0x3FFF) - 1 : v & 0x3FFF, h = plain ? (in.le16(d + 8) & 0x3FFF) - 1 : v >> 14 & 0x3FFF;
                    whole = new byte[] { (byte) (8 | (!plain && (v >> 28 & 1) != 0 ? 16 : 0)), 0, 0, 0, (byte) w, (byte) (w >> 8), (byte) (w >> 16), (byte) h, (byte) (h >> 8), (byte) (h >> 16) };
                }
                put(rest, was, at, Math.min(8 + (n + 1 & ~1), was.length - at));
            }
            at = d + (n + 1 & ~1);
        }
        if (whole == null) throw new IOException("a WebP file without a picture");
        chunk(rest, "EXIF", part(thumb));
        rest.write(last.toByteArray());
        final ByteArrayOutputStream first = new ByteArrayOutputStream();
        chunk(first, "VP8X", whole);
        put(head, "RIFF");
        head.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(4 + first.size() + rest.size()).array());
        put(head, "WEBP");
        head.write(first.toByteArray());
        head.write(rest.toByteArray());
        return head.toByteArray();
    }
}
