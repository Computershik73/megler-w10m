// Megler: what an app asks its WebViews for, said in the log with the flag trace-web-addresses.
//
// A sign-in service refuses an app whose redirect address it does not know (Microsoft's: "invalid_request: The provided value for
// the input parameter 'redirect_uri' is not valid", Outlook, issue #46), and neither its page nor the app's log says which address
// the app gave. This does, and says nothing of the user: of an address the scheme, the host and the path, of its query the names of
// the parameters, and the values of those alone that say which app asks and where the answer is to go.
package megler;

public final class WebAddresses {
    private WebAddresses() {}

    /* What a parameter's value may be said of: the app's own, the same for every user of it. */
    private static final java.util.List<String> APPS_OWN = java.util.Arrays.asList("redirect_uri", "client_id", "response_type", "response_mode");
    private static int sOn = -1;

    /** An app asks a WebView for an address (`how`: by which method). Said with the flag, which is read once. */
    public static void asked(String how, String url) {
        if (sOn < 0) sOn = Native.flag("trace-web-addresses") ? 1 : 0;
        if (sOn > 0) android.util.Log.i("WebView", "asked by " + how + " for " + said(url));
    }

    /** An address for the log. A segment of its path longer than a word may be a secret of the user's, and is said by its length. */
    static String said(String url) {
        if (url == null) return "null";
        int colon = url.indexOf(':'), query = url.indexOf('?'), fragment = url.indexOf('#');
        if (colon < 0 || !url.startsWith("//", colon + 1)) return (colon < 0 || colon > 12 ? "an address with no scheme" : url.substring(0, colon + 1)) + " (" + url.length() + " characters)";
        int end = fragment < 0 ? url.length() : fragment;
        if (query > end) query = -1;
        String place = url.substring(colon + 3, query < 0 ? end : query);
        int slash = place.indexOf('/'), user = place.lastIndexOf('@', slash < 0 ? place.length() : slash);
        StringBuilder b = new StringBuilder(url.substring(0, colon + 3));
        b.append(user < 0 ? "" : "(user)@").append(place, user + 1, slash < 0 ? place.length() : slash);
        if (slash >= 0) for (String s : place.substring(slash + 1).split("/", -1)) b.append('/').append(s.length() > 32 ? "(" + s.length() + " characters)" : s);
        if (query >= 0) {
            String others = "";
            char sep = '?';
            for (String p : url.substring(query + 1, end).split("&")) {
                int eq = p.indexOf('=');
                String name = eq < 0 ? p : p.substring(0, eq);
                if (eq >= 0 && APPS_OWN.contains(name)) {
                    b.append(sep).append(p);
                    sep = '&';
                } else others += (others.isEmpty() ? "" : ", ") + (name.length() > 32 ? "(" + name.length() + " characters)" : name);
            }
            if (!others.isEmpty()) b.append(" (and ").append(others).append(')');
        }
        return b.append(fragment < 0 ? "" : " (and a fragment)").toString();
    }
}
