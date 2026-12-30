/*
 * Copyright (C) 2015 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package megler;

import android.icu.lang.UCharacter;
import android.icu.lang.UProperty;
import android.icu.text.BreakIterator;

import java.util.ArrayList;
import java.util.Locale;

/**
 * Where a line of text may end: after Android's libs/minikin/WordBreaker.cpp, in Java. ICU's line breaks but for those after a hyphen (which are
 * hyphenation's, LineBreaks) and those Android does not want; and an e-mail address or a URL is broken as the Chicago Manual of Style has it.
 */
final class LineWords {
    /* The break iterators not in use: one is made of ICU's rules and dictionaries, which takes longer than a paragraph. */
    private static final ArrayList<LineWords> sKept = new ArrayList<>();
    private static final int KEPT = 4;

    private final Locale mLocale;
    private final BreakIterator mIcu;
    private char[] mText;
    private int mCurrent, mLast, mScanned;
    private boolean mInAddress;

    private LineWords(Locale locale) {
        mLocale = locale;
        mIcu = BreakIterator.getLineInstance(locale);
    }

    /** The words of a paragraph from its beginning on; to be given back with done(). */
    static LineWords of(char[] text, Locale locale) {
        LineWords w = null;
        if (locale == null) locale = Locale.getDefault();
        synchronized (sKept) {
            for (int i = sKept.size() - 1; i >= 0 && w == null; i--) if (sKept.get(i).mLocale.equals(locale)) w = sKept.remove(i);
        }
        if (w == null) w = new LineWords(locale);
        w.mText = text;
        w.mIcu.setText(new String(text));
        w.mCurrent = w.mLast = w.mScanned = 0;
        w.mInAddress = false;
        return w;
    }
    void done() {
        mText = null;
        mIcu.setText("");
        synchronized (sKept) {
            if (sKept.size() >= KEPT) sKept.remove(0);
            sKept.add(this);
        }
    }

    /** The end of the next word with the spaces after it, below 0 after the last. */
    int next() {
        mLast = mCurrent;
        lookForAddress();
        return mCurrent = mInAddress ? nextInAddress() : nextWord();
    }
    /** Whether the place next() gave is within an e-mail address or a URL: a line ends there only where it can end nowhere else. */
    boolean inAddress() { return mInAddress && mCurrent < mScanned; }

    /** The word itself, between the last two places: without the punctuation that opens it, and that and the spaces that close it. */
    int wordStart() {
        if (mInAddress) return mLast;
        int at = mLast;
        while (at < mCurrent) {
            int c = Character.codePointAt(mText, at, mCurrent), lb = UCharacter.getIntPropertyValue(c, UProperty.LINE_BREAK);
            if (lb != UCharacter.LineBreak.OPEN_PUNCTUATION && lb != UCharacter.LineBreak.QUOTATION) break;
            at += Character.charCount(c);
        }
        return at;
    }
    int wordEnd() {
        if (mInAddress) return mLast;
        int at = mCurrent;
        while (at > mLast) {
            int c = Character.codePointBefore(mText, at, mLast);
            switch (Character.getType(c)) {
                case Character.SPACE_SEPARATOR: case Character.CONTROL: case Character.DASH_PUNCTUATION: case Character.START_PUNCTUATION:
                case Character.END_PUNCTUATION: case Character.CONNECTOR_PUNCTUATION: case Character.OTHER_PUNCTUATION:
                case Character.INITIAL_QUOTE_PUNCTUATION: case Character.FINAL_QUOTE_PUNCTUATION: break;
                default: return at;
            }
            at -= Character.charCount(c);
        }
        return at;
    }

    private int nextWord() {
        int at = mCurrent >= mText.length ? BreakIterator.DONE : mIcu.following(mCurrent);
        while (!breaksAt(at)) at = mIcu.next();
        return at;
    }
    /** Hyphens in place of which, or after which, a line may end. */
    static boolean hyphen(int c) {
        return c == '-' || c == 0x058A || c == 0x05BE || c == 0x1400 || c == 0x2010 || c == 0x2013 || c == 0x2027 || c == 0x2E17 || c == 0x2E40;
    }
    private boolean breaksAt(int at) {
        if (at < 0 || at >= mText.length) return true;
        int before = Character.codePointBefore(mText, at), from = at - Character.charCount(before);
        /* (0x1039: MYANMAR SIGN VIRAMA, which stacks the letter after it.) */
        if (hyphen(before) || before == 0x00AD || before == 0x1039) return false;
        if (before < 0x200D && mText[at] < 0xD800) return true;
        int after = Character.codePointAt(mText, at);
        if (before == 0x200D && UCharacter.hasBinaryProperty(after, UProperty.EMOJI)) return false;
        if (UCharacter.hasBinaryProperty(after, UProperty.EMOJI_MODIFIER)) {
            if (before == 0xFE0F && from > 0) before = Character.codePointBefore(mText, from);
            if (UCharacter.hasBinaryProperty(before, UProperty.EMOJI_MODIFIER_BASE)) return false;
        }
        return true;
    }

    private void lookForAddress() {
        if (mLast < mScanned) return;
        final int none = 0, at = 1, colon = 2, slash = 3, slashes = 4;
        int state = none, i;
        for (i = mLast; i < mText.length; i++) {
            char c = mText[i];
            if (c <= ' ' || c > 0x7E) break;
            if (state == none && c == '@') state = at;
            else if (state == none && c == ':') state = colon;
            else if (state == colon || state == slash) state = c == '/' ? state + 1 : none;
        }
        mInAddress = state == at || state == slashes;
        /* (Accents after its end are its own.) */
        if (mInAddress && i < mText.length && !mIcu.isBoundary(i)) {
            i = mIcu.following(i);
            if (i < 0) i = mText.length;
        }
        mScanned = i;
    }
    private int nextInAddress() {
        char before = mText[mLast];
        int i;
        for (i = mLast + 1; i < mScanned; i++) {
            if (before == ':' || before == '=' || before == '&') break;
            if (before == '/' && i >= mLast + 2 && mText[i - 2] == '/') break;
            final char c = mText[i];
            if (before != '-') {
                if (c == '~' || c == '.' || c == ',' || c == '-' || c == '_' || c == '?' || c == '#' || c == '%' || c == '=' || c == '&') break;
                if (c == '/' && before != '/' && !(i + 1 < mScanned && mText[i + 1] == '/')) break;
            }
            before = c;
        }
        return i;
    }
}
