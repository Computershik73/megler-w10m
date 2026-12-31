package android.text.util;

import android.content.Context;
import android.telephony.PhoneNumberUtils;
import android.telephony.TelephonyManager;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.method.LinkMovementMethod;
import android.text.style.URLSpan;
import android.util.Patterns;
import android.widget.TextView;
import com.android.i18n.phonenumbers.PhoneNumberMatch;
import com.android.i18n.phonenumbers.PhoneNumberUtil;
import java.util.ArrayList;
import java.util.Locale;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Links made of what in a text looks like one -- a web address, an e-mail address, a phone number -- or of what an app's own pattern finds, as Android's:
 * the address begins with one of the schemes it may have, or is given the first of them; of two that lie over each other the one that begins first stays,
 * or the longer. (Six of the ten ways to ask for it made nothing: names and tags in an app's texts led nowhere.) Street addresses are not looked for.
 */
public class Linkify {
    public static final int WEB_URLS = 1, EMAIL_ADDRESSES = 2, PHONE_NUMBERS = 4, MAP_ADDRESSES = 8, ALL = WEB_URLS | EMAIL_ADDRESSES | PHONE_NUMBERS | MAP_ADDRESSES;
    public interface MatchFilter { boolean acceptMatch(CharSequence s, int start, int end); }
    public interface TransformFilter { String transformUrl(Matcher m, String url); }
    /** No web address of what is an e-mail's. */
    public static final MatchFilter sUrlMatchFilter = (s, start, end) -> start == 0 || s.charAt(start - 1) != '@';
    /** Five digits make a phone number. */
    public static final MatchFilter sPhoneNumberMatchFilter = (s, start, end) -> {
        int digits = 0;
        for (int i = start; i < end; i++) if (Character.isDigit(s.charAt(i)) && ++digits >= 5) return true;
        return false;
    };
    public static final TransformFilter sPhoneNumberTransformFilter = (match, url) -> Patterns.digitsAndPlusOnly(match);
    /* (A day by its numbers, and with the hour after it, is no number to call: 25.12.2024 10 has as many digits as a number in Russia or America, and Android makes a link of it.) */
    private static final Pattern DAY = Pattern.compile("(?:[12]\\d{3}([-. ])[01]?\\d\\1[0-3]?\\d|[0-3]?\\d([-. ])[01]?\\d\\2[12]\\d{3})(?:\\D+\\d{1,2})?|[0-3]?\\d([-. ])[01]?\\d\\3\\d{2}");
    private static final Function<String, URLSpan> LINK = URLSpan::new;

    private static final class Link {
        final String url;
        final int start, end;
        Link(String url, int start, int end) { this.url = url; this.start = start; this.end = end; }
    }

    public static final boolean addLinks(Spannable t, int mask) { return addLinks(t, mask, null); }
    public static final boolean addLinks(Spannable t, int mask, Function<String, URLSpan> made) {
        if (mask == 0 || containsUnsupportedCharacters(t.toString())) return false;
        for (URLSpan old : t.getSpans(0, t.length(), URLSpan.class)) t.removeSpan(old);
        final ArrayList<Link> links = new ArrayList<>();
        if ((mask & WEB_URLS) != 0) gather(links, t, Patterns.AUTOLINK_WEB_URL, new String[] { "http://", "https://", "rtsp://", "ftp://" }, sUrlMatchFilter, null);
        if ((mask & EMAIL_ADDRESSES) != 0) gather(links, t, Patterns.AUTOLINK_EMAIL_ADDRESS, new String[] { "mailto:" }, null, null);
        /* (What the phone's country, or the one a number says, has numbers like: a day, an order's number or a price is none. With no SIM the country is that of the phone's settings.) */
        if ((mask & PHONE_NUMBERS) != 0 && sPhoneNumberMatchFilter.acceptMatch(t, 0, t.length()))
            for (PhoneNumberMatch m : PhoneNumberUtil.getInstance().findNumbers(t.toString(), TelephonyManager.getDefault().getNetworkCountryIso().toUpperCase(Locale.ROOT), PhoneNumberUtil.Leniency.POSSIBLE, Long.MAX_VALUE))
                if (!DAY.matcher(m.rawString()).matches()) links.add(new Link("tel:" + PhoneNumberUtils.normalizeNumber(m.rawString()), m.start(), m.end()));
        links.sort((a, b) -> a.start != b.start ? a.start - b.start : b.end - a.end);
        for (int i = 0; i + 1 < links.size(); ) {
            final Link a = links.get(i), b = links.get(i + 1);
            if (b.start >= a.end) { i++; continue; }
            /* (One within the other, or the shorter; of two as long the one that begins first.) */
            links.remove(b.end <= a.end || a.end - a.start >= b.end - b.start ? i + 1 : i);
            if (i > 0) i--;
        }
        for (Link l : links) apply(t, l.url, l.start, l.end, made);
        return !links.isEmpty();
    }
    public static final boolean addLinks(TextView v, int mask) {
        if (mask == 0) return false;
        final CharSequence t = v.getText();
        final Spannable s = t instanceof Spannable ? (Spannable) t : SpannableString.valueOf(t);
        if (!addLinks(s, mask)) return false;
        moves(v);
        if (s != t) v.setText(s);
        return true;
    }
    public static final void addLinks(TextView v, Pattern p, String scheme) { addLinks(v, p, scheme, null, null, null); }
    public static final void addLinks(TextView v, Pattern p, String scheme, MatchFilter f, TransformFilter t) { addLinks(v, p, scheme, null, f, t); }
    public static final void addLinks(TextView v, Pattern p, String scheme, String[] schemes, MatchFilter f, TransformFilter t) {
        final SpannableString s = SpannableString.valueOf(v.getText());
        if (!addLinks(s, p, scheme, schemes, f, t)) return;
        v.setText(s);
        moves(v);
    }
    public static final boolean addLinks(Spannable s, Pattern p, String scheme) { return addLinks(s, p, scheme, null, null, null, null); }
    public static final boolean addLinks(Spannable s, Pattern p, String scheme, MatchFilter f, TransformFilter t) { return addLinks(s, p, scheme, null, f, t, null); }
    public static final boolean addLinks(Spannable s, Pattern p, String scheme, String[] schemes, MatchFilter f, TransformFilter t) { return addLinks(s, p, scheme, schemes, f, t, null); }
    public static final boolean addLinks(Spannable s, Pattern p, String scheme, String[] schemes, MatchFilter f, TransformFilter t, Function<String, URLSpan> made) {
        final String[] all = new String[schemes == null ? 1 : schemes.length + 1];
        all[0] = scheme == null ? "" : scheme.toLowerCase(Locale.ROOT);
        for (int i = 1; i < all.length; i++) all[i] = schemes[i - 1] == null ? "" : schemes[i - 1].toLowerCase(Locale.ROOT);
        final ArrayList<Link> links = new ArrayList<>();
        gather(links, s, p, all, f, t);
        for (Link l : links) apply(s, l.url, l.start, l.end, made);
        return !links.isEmpty();
    }

    private static void moves(TextView v) { if (!(v.getMovementMethod() instanceof LinkMovementMethod) && v.getLinksClickable()) v.setMovementMethod(LinkMovementMethod.getInstance()); }
    private static void gather(ArrayList<Link> links, Spannable s, Pattern p, String[] schemes, MatchFilter f, TransformFilter t) {
        final Matcher m = p.matcher(s);
        while (m.find()) if (f == null || f.acceptMatch(s, m.start(), m.end())) links.add(new Link(url(m.group(0), schemes, m, t), m.start(), m.end()));
    }
    private static String url(String url, String[] schemes, Matcher m, TransformFilter t) {
        if (t != null) url = t.transformUrl(m, url);
        for (String s : schemes) if (url.regionMatches(true, 0, s, 0, s.length())) return s + url.substring(s.length());
        return schemes.length > 0 ? schemes[0] + url : url;
    }
    private static void apply(Spannable s, String url, int start, int end, Function<String, URLSpan> made) { s.setSpan((made != null ? made : LINK).apply(url), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); }
    /** What turns the direction of the text round has no links: an address could be read otherwise than it leads. */
    public static boolean containsUnsupportedCharacters(String t) { return t.indexOf('\u202C') >= 0 || t.indexOf('\u202D') >= 0 || t.indexOf('\u202E') >= 0; }
}
