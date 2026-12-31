// Megler: the gender an app's texts address the user in (Android 14), as the app's code sets it: the app's configuration has it (megler.Look), and its texts of that gender (values-fr-feminine) are chosen.
package android.app;

import android.content.Context;
import android.content.res.Configuration;

public class GrammaticalInflectionManager {
    public static final java.util.Set<Integer> VALID_GRAMMATICAL_GENDER_VALUES = java.util.Collections.unmodifiableSet(new java.util.HashSet<>(java.util.Arrays.asList(
        Configuration.GRAMMATICAL_GENDER_NOT_SPECIFIED, Configuration.GRAMMATICAL_GENDER_NEUTRAL, Configuration.GRAMMATICAL_GENDER_FEMININE, Configuration.GRAMMATICAL_GENDER_MASCULINE)));
    private final Context mContext;
    GrammaticalInflectionManager() { this(null, null); }
    public GrammaticalInflectionManager(Context context, IGrammaticalInflectionManager service) { mContext = context; }
    public int getApplicationGrammaticalGender() { return mContext == null ? megler.Look.appGender() : mContext.getResources().getConfiguration().getGrammaticalGender(); }
    public void setRequestedApplicationGrammaticalGender(int gender) {
        if (!VALID_GRAMMATICAL_GENDER_VALUES.contains(gender)) throw new IllegalArgumentException("Unknown grammatical gender");
        megler.Look.setAppGender(gender);
    }
    public int getSystemGrammaticalGender() { return Configuration.GRAMMATICAL_GENDER_NOT_SPECIFIED; }
    public int peekSystemGrammaticalGenderByUserId(int userId) { return Configuration.GRAMMATICAL_GENDER_NOT_SPECIFIED; }
    public void setSystemWideGrammaticalGender(int gender) {}
}
