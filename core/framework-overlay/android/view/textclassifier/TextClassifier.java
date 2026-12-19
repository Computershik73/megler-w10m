// The generated stub (core/framework/gen-src, tools/compat/genstubs.py) but for NO_OP, which is Android's: a classifier that
// does nothing, never null. Chromium's WebView logs a text selection to the session TextClassificationManager makes, and
// with NO_OP null (and the manager's session with it) a selection in a WebView -- a long press, a double click, a paste into
// Google's sign-in page -- ended the app on a NullPointerException in TextClassifier.onSelectionEvent. EntityConfig is
// Android's, with its Builder; and the default methods answer as Android's do (no links, the selection as asked, an empty
// classification and language, no conversation actions) where they answered null.
package android.view.textclassifier;

@SuppressWarnings({"unchecked", "rawtypes", "deprecation"})
public interface TextClassifier {
    int CLASSIFIER_TYPE_ANDROID_DEFAULT = 2;
    int CLASSIFIER_TYPE_DEVICE_DEFAULT = 1;
    int CLASSIFIER_TYPE_SELF_PROVIDED = 0;
    int DEFAULT_SYSTEM = 2;
    java.lang.String EXTRA_FROM_TEXT_CLASSIFIER = "android.view.textclassifier.extra.FROM_TEXT_CLASSIFIER";
    java.lang.String EXTRA_SMS_RETRIEVER_HASH_MATCHED_PACKAGE = "sms-retriever-hash-matched-package";
    java.lang.String EXTRA_TEXT_ORIGIN_PACKAGE = "android.view.textclassifier.extra.TEXT_ORIGIN_PACKAGE";
    java.lang.String HINT_TEXT_IS_EDITABLE = "android.text_is_editable";
    java.lang.String HINT_TEXT_IS_NOT_EDITABLE = "android.text_is_not_editable";
    int LOCAL = 0;
    java.lang.String LOG_TAG = "androidtc";
    android.view.textclassifier.TextClassifier NO_OP = new android.view.textclassifier.TextClassifier() {
        @Override public java.lang.String toString() { return "TextClassifier.NO_OP"; }
    };
    int SYSTEM = 1;
    java.lang.String TYPE_ADDRESS = "address";
    java.lang.String TYPE_DATE = "date";
    java.lang.String TYPE_DATE_TIME = "datetime";
    java.lang.String TYPE_DICTIONARY = "dictionary";
    java.lang.String TYPE_EMAIL = "email";
    java.lang.String TYPE_FLIGHT_NUMBER = "flight";
    java.lang.String TYPE_OTHER = "other";
    java.lang.String TYPE_OTP = "otp";
    java.lang.String TYPE_PHONE = "phone";
    java.lang.String TYPE_SMS_RETRIEVER_OTP = "sms_retriever_otp";
    java.lang.String TYPE_UNKNOWN = "";
    java.lang.String TYPE_URL = "url";
    java.lang.String WIDGET_TYPE_CLIPBOARD = "clipboard";
    java.lang.String WIDGET_TYPE_CUSTOM_EDITTEXT = "customedit";
    java.lang.String WIDGET_TYPE_CUSTOM_TEXTVIEW = "customview";
    java.lang.String WIDGET_TYPE_CUSTOM_UNSELECTABLE_TEXTVIEW = "nosel-customview";
    java.lang.String WIDGET_TYPE_EDITTEXT = "edittext";
    java.lang.String WIDGET_TYPE_EDIT_WEBVIEW = "edit-webview";
    java.lang.String WIDGET_TYPE_NOTIFICATION = "notification";
    java.lang.String WIDGET_TYPE_TEXTVIEW = "textview";
    java.lang.String WIDGET_TYPE_UNKNOWN = "unknown";
    java.lang.String WIDGET_TYPE_UNSELECTABLE_TEXTVIEW = "nosel-textview";
    java.lang.String WIDGET_TYPE_WEBVIEW = "webview";
    static java.lang.String typeToString(int p0) { return null; }
    default android.view.textclassifier.TextClassification classifyText(android.view.textclassifier.TextClassification.Request p0) { return android.view.textclassifier.TextClassification.EMPTY; }
    default android.view.textclassifier.TextClassification classifyText(java.lang.CharSequence p0, int p1, int p2, android.os.LocaleList p3) { return android.view.textclassifier.TextClassification.EMPTY; }
    default void destroy() {}
    default android.view.textclassifier.TextLanguage detectLanguage(android.view.textclassifier.TextLanguage.Request p0) { return new android.view.textclassifier.TextLanguage.Builder().build(); }
    default android.view.textclassifier.TextLinks generateLinks(android.view.textclassifier.TextLinks.Request p0) { return new android.view.textclassifier.TextLinks.Builder(String.valueOf(p0.getText())).build(); }
    default int getMaxGenerateLinksTextLength() { return Integer.MAX_VALUE; }
    default boolean isDestroyed() { return false; }
    default void onSelectionEvent(android.view.textclassifier.SelectionEvent p0) {}
    default void onTextClassifierEvent(android.view.textclassifier.TextClassifierEvent p0) {}
    default android.view.textclassifier.ConversationActions suggestConversationActions(android.view.textclassifier.ConversationActions.Request p0) { return new android.view.textclassifier.ConversationActions(java.util.Collections.emptyList(), null); }
    default android.view.textclassifier.TextSelection suggestSelection(android.view.textclassifier.TextSelection.Request p0) { return new android.view.textclassifier.TextSelection.Builder(p0.getStartIndex(), p0.getEndIndex()).build(); }
    default android.view.textclassifier.TextSelection suggestSelection(java.lang.CharSequence p0, int p1, int p2, android.os.LocaleList p3) { return new android.view.textclassifier.TextSelection.Builder(p1, p2).build(); }
    /** Megler: Android's EntityConfig (the stub's was an empty abstract class, and its Builder none at all: Instagram's text
     *  links ended on NoClassDefFoundError TextClassifier$EntityConfig$Builder, reports #4 #46). */
    public static final class EntityConfig implements android.os.Parcelable {
        private final java.util.List<String> mIncludedTypes, mExcludedTypes, mHints;
        private final boolean mIncludeTypesFromTextClassifier;
        private EntityConfig(java.util.Collection<String> included, java.util.Collection<String> excluded, java.util.Collection<String> hints, boolean fromClassifier) {
            mIncludedTypes = included == null ? java.util.Collections.<String>emptyList() : new java.util.ArrayList<String>(included);
            mExcludedTypes = excluded == null ? java.util.Collections.<String>emptyList() : new java.util.ArrayList<String>(excluded);
            mHints = hints == null ? java.util.Collections.<String>emptyList() : java.util.Collections.unmodifiableList(new java.util.ArrayList<String>(hints));
            mIncludeTypesFromTextClassifier = fromClassifier;
        }
        public static EntityConfig create(java.util.Collection<String> hints, java.util.Collection<String> includedEntityTypes, java.util.Collection<String> excludedEntityTypes) {
            return new EntityConfig(includedEntityTypes, excludedEntityTypes, hints, true);
        }
        public static EntityConfig createWithExplicitEntityList(java.util.Collection<String> entityTypes) { return new EntityConfig(entityTypes, null, null, false); }
        public static EntityConfig createWithHints(java.util.Collection<String> hints) { return new EntityConfig(null, null, hints, true); }
        public java.util.Collection<String> resolveEntityListModifications(java.util.Collection<String> entityTypes) {
            java.util.HashSet<String> finalSet = new java.util.HashSet<String>();
            if (mIncludeTypesFromTextClassifier && entityTypes != null) finalSet.addAll(entityTypes);
            finalSet.addAll(mIncludedTypes);
            finalSet.removeAll(mExcludedTypes);
            return finalSet;
        }
        public java.util.Collection<String> getHints() { return mHints; }
        public java.util.Collection<String> getIncludedTypes() { return mIncludedTypes; }
        public java.util.Collection<String> getExcludedTypes() { return mExcludedTypes; }
        public boolean shouldIncludeTypesFromTextClassifier() { return mIncludeTypesFromTextClassifier; }
        public int describeContents() { return 0; }
        public void writeToParcel(android.os.Parcel dest, int flags) {
            dest.writeStringList(mIncludedTypes);
            dest.writeStringList(mExcludedTypes);
            dest.writeStringList(mHints);
            dest.writeInt(mIncludeTypesFromTextClassifier ? 1 : 0);
        }
        public static final android.os.Parcelable.Creator<EntityConfig> CREATOR = new android.os.Parcelable.Creator<EntityConfig>() {
            public EntityConfig createFromParcel(android.os.Parcel in) {
                java.util.ArrayList<String> inc = new java.util.ArrayList<String>(), exc = new java.util.ArrayList<String>(), hints = new java.util.ArrayList<String>();
                in.readStringList(inc);
                in.readStringList(exc);
                in.readStringList(hints);
                return new EntityConfig(inc, exc, hints, in.readInt() == 1);
            }
            public EntityConfig[] newArray(int size) { return new EntityConfig[size]; }
        };
        public static final class Builder {
            private java.util.Collection<String> mIncluded, mExcluded, mHints;
            private boolean mFromClassifier = true;
            public Builder() {}
            public Builder setIncludedTypes(java.util.Collection<String> includedTypes) { mIncluded = includedTypes; return this; }
            public Builder setExcludedTypes(java.util.Collection<String> excludedTypes) { mExcluded = excludedTypes; return this; }
            public Builder setHints(java.util.Collection<String> hints) { mHints = hints; return this; }
            public Builder includeTypesFromTextClassifier(boolean includeTypesFromTextClassifier) { mFromClassifier = includeTypesFromTextClassifier; return this; }
            public EntityConfig build() { return new EntityConfig(mIncluded, mExcluded, mHints, mFromClassifier); }
        }
    }
    public static final class Utils {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public Utils() {}
        public static android.view.textclassifier.TextLinks generateLegacyLinks(android.view.textclassifier.TextLinks.Request p0) { return null; }
        public static java.lang.String getSubString(java.lang.String p0, int p1, int p2, int p3) { return null; }
    }
}
