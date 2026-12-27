package android.app;
public final class RemoteInput implements android.os.Parcelable {
    public static final String RESULTS_CLIP_LABEL = "android.remoteinput.results", EXTRA_RESULTS_DATA = "android.remoteinput.resultsData";
    /*
     * The answers to a reply, as Android carries them: in an intent of their own that goes along as the ClipData of the one that is
     * sent (its label RESULTS_CLIP_LABEL). What was typed or chosen stands there under each input's key in EXTRA_RESULTS_DATA, data (a
     * picture's Uri) by its type, and where the answer came from. Who sends the reply puts them in (megler.Notifications), and the
     * app's receiver reads them out: getResultsFromIntent answered null, and a reply had nothing in it.
     */
    private static final String EXTRA_DATA_TYPE_RESULTS_DATA = "android.remoteinput.dataTypeResultsData", EXTRA_RESULTS_SOURCE = "android.remoteinput.resultsSource";
    private static android.content.Intent resultsOf(android.content.Intent i) {
        android.content.ClipData clip = i.getClipData();
        if (clip == null) return null;
        android.content.ClipDescription d = clip.getDescription();
        if (!d.hasMimeType(android.content.ClipDescription.MIMETYPE_TEXT_INTENT) || !RESULTS_CLIP_LABEL.equals(d.getLabel())) return null;
        return clip.getItemAt(0).getIntent();
    }
    private static android.content.Intent resultsFor(android.content.Intent i) { android.content.Intent r = resultsOf(i); return r != null ? r : new android.content.Intent(); }
    private static void carry(android.content.Intent i, android.content.Intent results) { i.setClipData(android.content.ClipData.newIntent(RESULTS_CLIP_LABEL, results)); }
    public static android.os.Bundle getResultsFromIntent(android.content.Intent i) {
        android.content.Intent r = resultsOf(i);
        return r == null || r.getExtras() == null ? null : r.getExtras().getBundle(EXTRA_RESULTS_DATA);
    }
    public static void addResultsToIntent(RemoteInput[] r, android.content.Intent i, android.os.Bundle b) {
        android.content.Intent results = resultsFor(i);
        android.os.Bundle all = results.getBundleExtra(EXTRA_RESULTS_DATA);
        if (all == null) all = new android.os.Bundle();
        for (RemoteInput in : r) {
            Object said = b.get(in.getResultKey());
            if (said instanceof CharSequence) all.putCharSequence(in.getResultKey(), (CharSequence) said);
        }
        results.putExtra(EXTRA_RESULTS_DATA, all);
        carry(i, results);
    }
    /*
     * What a reply of a notification's action asks for, as it was built: its result's key, label and choices, whether free text
     * and which data types are allowed, its extras. The builder kept nothing and the getters answered null or false: AndroidX's
     * RemoteInput reads them back (getChoices, getLabel) in 62 of 205 apps (stubaudit, 2026-11-23).
     */
    private String mResultKey;
    private CharSequence mLabel;
    private CharSequence[] mChoices;
    private boolean mAllowFreeFormInput = true;
    private int mEditChoices = EDIT_CHOICES_BEFORE_SENDING_AUTO;
    private java.util.Set<String> mDataTypes = new java.util.HashSet<>();
    private android.os.Bundle mExtras = new android.os.Bundle();
    public String getResultKey() { return mResultKey; } public int describeContents() { return 0; }
    public java.lang.CharSequence getLabel() { return mLabel; }
    public java.lang.CharSequence[] getChoices() { return mChoices; }
    public boolean getAllowFreeFormInput() { return mAllowFreeFormInput; }
    public int getEditChoicesBeforeSending() { return mEditChoices; }
    public java.util.Set getAllowedDataTypes() { return mDataTypes; }
    public boolean isDataOnly() { return !mAllowFreeFormInput && (mChoices == null || mChoices.length == 0) && !mDataTypes.isEmpty(); }
    public android.os.Bundle getExtras() { return mExtras; }
    public static final class Builder {
        private final RemoteInput r = new RemoteInput();
        public Builder(String k) { if (k == null) throw new IllegalArgumentException("Result key can't be null"); r.mResultKey = k; }
        public Builder setLabel(CharSequence l) { r.mLabel = l; return this; }
        public Builder setChoices(CharSequence[] c) { r.mChoices = c == null ? null : c.clone(); return this; }
        public Builder setAllowFreeFormInput(boolean b) { r.mAllowFreeFormInput = b; return this; }
        public Builder addExtras(android.os.Bundle e) { if (e != null) r.mExtras.putAll(e); return this; }
        public android.os.Bundle getExtras() { return r.mExtras; }
        public android.app.RemoteInput.Builder setAllowDataType(java.lang.String p0, boolean p1) { if (p1) r.mDataTypes.add(p0); else r.mDataTypes.remove(p0); return this; }
        public android.app.RemoteInput.Builder setEditChoicesBeforeSending(int p0) { r.mEditChoices = p0; return this; }
        public RemoteInput build() {
            if (r.mEditChoices == EDIT_CHOICES_BEFORE_SENDING_ENABLED && !r.mAllowFreeFormInput) throw new IllegalArgumentException("setEditChoicesBeforeSending requires setAllowFreeFormInput");
            RemoteInput x = new RemoteInput();
            x.mResultKey = r.mResultKey; x.mLabel = r.mLabel; x.mChoices = r.mChoices; x.mAllowFreeFormInput = r.mAllowFreeFormInput;
            x.mEditChoices = r.mEditChoices; x.mDataTypes = new java.util.HashSet<>(r.mDataTypes); x.mExtras = new android.os.Bundle(r.mExtras);
            return x;
        }
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public static final android.os.Parcelable.Creator CREATOR = megler.Parcels.kept(android.app.RemoteInput.class);
    public void writeToParcel(android.os.Parcel p0, int p1) { megler.Parcels.write(p0, this); }
    public static final int EDIT_CHOICES_BEFORE_SENDING_AUTO = 0;
    public static final int EDIT_CHOICES_BEFORE_SENDING_DISABLED = 1;
    public static final int EDIT_CHOICES_BEFORE_SENDING_ENABLED = 2;
    public static final int SOURCE_CHOICE = 1;
    public static int SOURCE_FREE_FORM_INPUT;
    public static void addDataResultToIntent(android.app.RemoteInput p0, android.content.Intent p1, java.util.Map p2) {
        android.content.Intent results = resultsFor(p1);
        for (Object o : p2.entrySet()) {
            java.util.Map.Entry e = (java.util.Map.Entry) o;
            if (e.getKey() == null) continue;
            String key = EXTRA_DATA_TYPE_RESULTS_DATA + e.getKey();
            android.os.Bundle all = results.getBundleExtra(key);
            if (all == null) all = new android.os.Bundle();
            all.putString(p0.getResultKey(), e.getValue().toString());
            results.putExtra(key, all);
        }
        carry(p1, results);
    }
    public static java.util.Map getDataResultsFromIntent(android.content.Intent p0, java.lang.String p1) {
        android.content.Intent r = resultsOf(p0);
        if (r == null) return null;
        java.util.HashMap<String, android.net.Uri> found = new java.util.HashMap<>();
        if (r.getExtras() != null) for (String key : r.getExtras().keySet()) {
            if (!key.startsWith(EXTRA_DATA_TYPE_RESULTS_DATA) || key.length() == EXTRA_DATA_TYPE_RESULTS_DATA.length()) continue;
            android.os.Bundle all = r.getBundleExtra(key);
            String uri = all != null ? all.getString(p1) : null;
            if (uri != null && !uri.isEmpty()) found.put(key.substring(EXTRA_DATA_TYPE_RESULTS_DATA.length()), android.net.Uri.parse(uri));
        }
        return found.isEmpty() ? null : found;
    }
    public static int getResultsSource(android.content.Intent p0) { android.content.Intent r = resultsOf(p0); return r == null ? 0 : r.getIntExtra(EXTRA_RESULTS_SOURCE, 0); }
    public static void setResultsSource(android.content.Intent p0, int p1) { android.content.Intent r = resultsFor(p0); r.putExtra(EXTRA_RESULTS_SOURCE, p1); carry(p0, r); }
    // ---- end of generated members
}
