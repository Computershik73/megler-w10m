package megler.test.actions;

import android.content.SearchRecentSuggestionsProvider;

/** What was searched for before, suggested again. */
public class Recent extends SearchRecentSuggestionsProvider {
    static final String AUTHORITY = "megler.test.actions.recent";
    public Recent() { setupSuggestions(AUTHORITY, DATABASE_MODE_QUERIES); }
}
