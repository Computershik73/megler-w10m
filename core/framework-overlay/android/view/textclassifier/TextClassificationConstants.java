// Android's TextClassificationConstants with the values it has where the phone's maker set none (its DeviceConfig is empty here).
package android.view.textclassifier;

/** What the classifier of texts may do: read by TextView's editor. */
public final class TextClassificationConstants {
    public boolean isLocalTextClassifierEnabled() { return true; }
    public boolean isSystemTextClassifierEnabled() { return true; }
    public boolean isModelDarkLaunchEnabled() { return false; }
    public boolean isSmartSelectionEnabled() { return true; }
    public boolean isSmartTextShareEnabled() { return true; }
    public boolean isSmartLinkifyEnabled() { return true; }
    public boolean isSmartSelectionAnimationEnabled() { return true; }
    public int getGenerateLinksMaxTextLength() { return 100 * 1000; }
    public int getSmartSelectionTrimDelta() { return 120; }
}
