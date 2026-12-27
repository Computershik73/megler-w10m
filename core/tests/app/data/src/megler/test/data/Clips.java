package megler.test.data;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.URLSpan;
import android.util.Log;

/**
 * The clipboard: a clip whole for the app and its text for Windows (android.content.ClipboardManager), another program's text put there
 * behind its back (megler.Native.setClipboard, which tells the manager nothing), and the listeners, told later.
 */
final class Clips {
    private Clips() {}

    private static String windows() throws Exception { return (String) Class.forName("megler.Native").getMethod("getClipboard").invoke(null); }
    private static void windows(String text) throws Exception { Class.forName("megler.Native").getMethod("setClipboard", String.class).invoke(null, text); }

    private static void is(StringBuilder bad, String what, Object want, Object got) {
        if (want == null ? got != null : !want.equals(got)) bad.append("; ").append(what).append(": ").append(got).append(", not ").append(want);
    }

    /* What a clip is, in a line. */
    private static String said(ClipData c) {
        if (c == null) return "none";
        final StringBuilder all = new StringBuilder().append(c.getDescription().getLabel()).append(" [");
        for (int i = 0; i < c.getDescription().getMimeTypeCount(); i++) all.append(i > 0 ? " " : "").append(c.getDescription().getMimeType(i));
        all.append(']');
        for (int i = 0; i < c.getItemCount(); i++) {
            final ClipData.Item item = c.getItemAt(i);
            all.append(i > 0 ? ", " : " ").append(item.getText()).append('/').append(item.getHtmlText()).append('/').append(item.getUri()).append('/').append(item.getIntent() == null ? null : item.getIntent().getAction());
        }
        return all.toString();
    }

    static String all(Activity a) throws Exception {
        final StringBuilder bad = new StringBuilder();
        final ClipboardManager board = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
        is(bad, "one for all", board, a.getApplicationContext().getSystemService(ClipboardManager.class));
        // A link to a picture, as an app that copies one puts it there: nobody opens it, it is no text, and Windows' clipboard has none.
        final Uri picture = Uri.parse("content://megler.test.data.nowhere/picture.png");
        board.setPrimaryClip(ClipData.newRawUri("a picture", picture));
        is(bad, "a picture", "a picture [text/uri-list] null/null/" + picture + "/null", said(board.getPrimaryClip()));
        is(bad, "a picture as text", "true false ", board.hasPrimaryClip() + " " + board.hasText() + " " + board.getText());
        is(bad, "Windows of a picture", "", windows());
        // A text with a style that is sent and one that is not; what is done to it, or to what came out, afterwards is not done to the clip.
        final SpannableStringBuilder text = new SpannableStringBuilder("read this");
        text.setSpan(new URLSpan("https://megler.example/"), 5, 9, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new Object(), 0, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        final long before = System.currentTimeMillis();
        final ClipData given = ClipData.newPlainText("read", text);
        board.setPrimaryClip(given);
        text.append(", later");
        given.addItem(new ClipData.Item("later"));
        final ClipData first = board.getPrimaryClip();
        first.addItem(new ClipData.Item("mine"));
        final ClipData got = board.getPrimaryClip();
        final CharSequence t = got.getItemAt(0).getText();
        is(bad, "a text", "read [text/plain] read this/null/null/null", said(got));
        is(bad, "its styles", "1 https://megler.example/ 5 9", !(t instanceof Spanned) ? "none" : ((Spanned) t).getSpans(0, t.length(), Object.class).length + " "
                + ((Spanned) t).getSpans(0, t.length(), URLSpan.class)[0].getURL() + " " + ((Spanned) t).getSpanStart(((Spanned) t).getSpans(0, t.length(), URLSpan.class)[0]) + " "
                + ((Spanned) t).getSpanEnd(((Spanned) t).getSpans(0, t.length(), URLSpan.class)[0]));
        final long since = got.getDescription().getTimestamp();
        is(bad, "its time", true, since >= before && since <= System.currentTimeMillis());
        is(bad, "Windows of a text", "read this", windows());
        // Several things: a line each, and nothing of what only the app that serves it can open.
        final ClipData many = ClipData.newHtmlText("many", "one", "<b>one</b>");
        many.addItem(new ClipData.Item(picture));
        many.addItem(new ClipData.Item(Uri.parse("https://megler.example/two")));
        many.addItem(new ClipData.Item(new Intent("megler.three")));
        board.setPrimaryClip(many);
        is(bad, "several", "many [text/html] one/<b>one</b>/null/null, null/null/" + picture + "/null, null/null/https://megler.example/two/null, null/null/null/megler.three", said(board.getPrimaryClip()));
        is(bad, "Windows of several", "one\nhttps://megler.example/two\nintent:#Intent;action=megler.three;end", windows());
        // The same text with Windows' ends of lines is still that clip.
        windows("one\r\nhttps://megler.example/two\r\nintent:#Intent;action=megler.three;end");
        is(bad, "Windows' lines", 4, board.getPrimaryClip().getItemCount());
        // Another program's text: that alone, and known since it was first seen, however often it is asked for; and the next one later.
        windows("other");
        final long seen = System.currentTimeMillis();
        final ClipDescription d = board.getPrimaryClipDescription();
        is(bad, "another program's", " [text/plain] other/null/null/null", said(board.getPrimaryClip()));
        is(bad, "its time", true, d.getTimestamp() >= seen && d.getTimestamp() <= System.currentTimeMillis());
        Thread.sleep(5);
        is(bad, "its time again", d.getTimestamp(), board.getPrimaryClipDescription().getTimestamp());
        windows("another");
        is(bad, "the next one's time", true, board.getPrimaryClipDescription().getTimestamp() > d.getTimestamp());
        // Emptied by another program, and by the app.
        windows("");
        is(bad, "emptied", "none false false null null", said(board.getPrimaryClip()) + " " + board.hasPrimaryClip() + " " + board.hasText() + " " + board.getText() + " " + board.getPrimaryClipDescription());
        board.setText("again");
        is(bad, "again", "again true", board.getText() + " " + board.hasText());
        board.clearPrimaryClip();
        is(bad, "cleared", "none false ", said(board.getPrimaryClip()) + " " + board.hasText() + " " + windows());
        try { board.setPrimaryClip(null); bad.append("; null was taken"); } catch (NullPointerException e) { /* as Android */ }
        heard(board);
        return bad.length() == 0 ? "" : bad.substring(2);
    }

    /* Told on the main thread, once for each change and not within it; one that is taken away again not at all. Said by the step "clipboard-heard".
       (What is in the clipboard by then is not asked: the steps after this one run before the loop does, and copy things too.) */
    private static void heard(final ClipboardManager board) {
        final StringBuilder told = new StringBuilder();
        final ClipboardManager.OnPrimaryClipChangedListener on = () -> told.append(Looper.myLooper() == Looper.getMainLooper() ? "main; " : "elsewhere; ");
        final ClipboardManager.OnPrimaryClipChangedListener gone = () -> told.append("the one taken away; ");
        board.addPrimaryClipChangedListener(gone);
        board.addPrimaryClipChangedListener(on);
        board.removePrimaryClipChangedListener(gone);
        board.setPrimaryClip(ClipData.newPlainText(null, "heard"));
        told.append("not yet; ");
        new Handler(Looper.getMainLooper()).post(() -> {
            board.removePrimaryClipChangedListener(on);
            Log.i("DataTest", "clipboard-heard " + ("not yet; main; ".contentEquals(told) ? "ok" : "FAILED: " + told));
        });
    }
}
