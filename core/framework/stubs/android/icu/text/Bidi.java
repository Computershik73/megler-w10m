package android.icu.text;
/** To compile against: libcore's own ICU has it. */
public class Bidi {
    public static final byte LEVEL_DEFAULT_LTR = 0x7e, LEVEL_DEFAULT_RTL = 0x7f, LTR = 0, RTL = 1, MIXED = 3, NEUTRAL = 3;
    public Bidi(int maxLength, int maxRunCount) {}
    public void setPara(char[] text, byte paraLevel, byte[] embeddingLevels) {}
    public void setCustomClassifier(BidiClassifier classifier) {}
    public byte getLevelAt(int charIndex) { return 0; }
    public byte[] getLevels() { return null; }
    public byte getParaLevel() { return 0; }
    public byte getDirection() { return 0; }
}
