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

import java.util.Arrays;
import java.util.Locale;

/**
 * Where the lines of a paragraph end, after Android's libs/minikin (GreedyLineBreaker.cpp, OptimalLineBreaker.cpp, Hyphenator.cpp), in Java over the
 * measures android.graphics.text.MeasuredText has: each line as long as it can be, or the paragraph's lines all together as even as they can be.
 * There are no patterns of hyphenation here: a line ends after a hyphen, or at a soft hyphen, which is drawn then.
 */
public final class LineBreaks {
    /** A stretch of the paragraph in one font. */
    public static final class Run {
        public int end;
        public boolean rtl, replaced;       /* replaced: a ReplacementSpan's, never broken */
        public float em;                    /* its text size, by its scale */
        public float hyphen;                /* how wide the hyphen is that stands for a soft one; looked for where the run has one */
        public Locale locale;
    }
    /** How wide each line may be. */
    public static final class Widths {
        public float first, rest;
        public int firstLines, offset;
        public int[] indents;
        double at(int line) {
            double w = line < firstLines ? first : rest;
            if (indents != null && indents.length > 0) w -= indents[Math.min(line + offset, indents.length - 1)];
            return Math.max(0, w);
        }
        double least() {
            double w = at(0);
            int all = indents == null ? 0 : Math.max(0, indents.length - offset);
            for (int i = 1; i <= all; i++) w = Math.min(w, at(i));
            return Math.min(w, at(firstLines));
        }
    }
    public static final int TAB = 1 << 29;
    /* A hyphen's kind (Hyphenator.h, HyphenationType), and what it does to the end of its line and to the beginning of the next (Paint's *_HYPHEN_EDIT_*). */
    private static final byte NO_BREAK = 0, HYPHEN = 1, ARMENIAN = 2, UCAS = 4, NO_HYPHEN = 5, JOINED = 8;
    private static int endEdit(byte kind) { return kind == HYPHEN ? 2 : kind == ARMENIAN ? 3 : kind == UCAS ? 5 : kind == JOINED ? 6 : 0; }
    private static int startEdit(byte kind) { return kind == JOINED ? 2 : 0; }
    /* (A width and the text that was measured for it are added up in different orders.) */
    private static final double NEARLY = 0.01;

    private final char[] mText;
    private final float[] mW;
    private final Run[] mRuns;
    private final int mRunCount;
    private final Widths mLimits;

    /** The result: how many lines, and of each where it ends, how wide it is without the spaces at its end, TAB and the hyphens' edits. */
    public int lines;
    public int[] ends = new int[4], flags = new int[4];
    public float[] widths = new float[4];

    private LineBreaks(char[] text, float[] widths, Run[] runs, int runCount, Widths limits) { mText = text; mW = widths; mRuns = runs; mRunCount = runCount; mLimits = limits; }

    public static LineBreaks compute(char[] text, float[] widths, Run[] runs, int runCount, Widths limits, float[] tabs, float tab, boolean even, boolean balanced,
                                     int hyphenation, boolean justified) {
        final LineBreaks b = new LineBreaks(text, widths, runs, runCount, limits);
        final int n = text.length;
        if (n == 0) return b;
        /* All on one line: most texts. */
        double sum = 0, wide = 0;
        boolean hasTab = false;
        for (int i = 0; i < n && !hasTab; i++) {
            hasTab = text[i] == '\t';
            sum += widths[i];
            if (!isLineEndSpace(text[i])) wide = sum;
        }
        if (!hasTab && wide <= limits.at(0) + NEARLY) b.add(n, wide, 0);
        else if (!even || hasTab) b.new Greedy(tabs, tab, hyphenation != 0).process();
        else b.new Even(balanced, hyphenation, justified).process();
        return b;
    }
    private void add(int end, double width, int flag) {
        if (lines == ends.length) {
            ends = Arrays.copyOf(ends, lines * 2);
            flags = Arrays.copyOf(flags, lines * 2);
            widths = Arrays.copyOf(widths, lines * 2);
        }
        ends[lines] = end;
        flags[lines] = flag;
        widths[lines++] = (float) width;
    }

    /** A space that goes away at a line's end. */
    static boolean isLineEndSpace(char c) {
        return c == ' ' || c == '\n' || c >= 0x1680 && (c == 0x1680 || c >= 0x2000 && c <= 0x200A && c != 0x2007 || c == 0x205F || c == 0x3000);
    }

    /* ---- where a word may be broken */

    private static boolean hyphenates(char[] text, int from, int to) {
        for (int i = from; i < to; i++) if (text[i] == 0xAD || LineWords.hyphen(text[i])) return true;
        return false;
    }
    /* What the break before the char at i of the word from..to is (Hyphenator::hyphenateWithNoPatterns; a word is cut at spaces that do not break too). */
    private byte kind(int from, int i) {
        final char before = mText[i - 1];
        if (i - 1 <= from || mText[i - 2] == 0xA0) return NO_BREAK;
        if (LineWords.hyphen(before)) return NO_HYPHEN;
        if (before != 0xAD) return NO_BREAK;
        final Character.UnicodeScript s = Character.UnicodeScript.of(Character.codePointAt(mText, i));
        switch (s) {
            case KANNADA: case MALAYALAM: case TAMIL: case TELUGU: return NO_HYPHEN;
            case ARMENIAN: return ARMENIAN;
            case CANADIAN_ABORIGINAL: return UCAS;
            case ARABIC: return joins(i) ? JOINED : HYPHEN;
            default: return HYPHEN;
        }
    }
    private static int joining(char c) { return android.icu.lang.UCharacter.getIntPropertyValue(c, android.icu.lang.UProperty.JOINING_TYPE); }
    private boolean joins(int i) {
        int type = android.icu.lang.UCharacter.JoiningType.NON_JOINING, k;
        for (k = i; k < mText.length && (type = joining(mText[k])) == android.icu.lang.UCharacter.JoiningType.TRANSPARENT; k++) {}
        if (type != android.icu.lang.UCharacter.JoiningType.DUAL_JOINING && type != android.icu.lang.UCharacter.JoiningType.RIGHT_JOINING
            && type != android.icu.lang.UCharacter.JoiningType.JOIN_CAUSING) return false;
        type = android.icu.lang.UCharacter.JoiningType.NON_JOINING;
        for (k = i - 2; k >= 0 && (type = joining(mText[k])) == android.icu.lang.UCharacter.JoiningType.TRANSPARENT; k--) {}
        return type == android.icu.lang.UCharacter.JoiningType.DUAL_JOINING || type == android.icu.lang.UCharacter.JoiningType.LEFT_JOINING
            || type == android.icu.lang.UCharacter.JoiningType.JOIN_CAUSING;
    }
    private double sum(int from, int to) {
        double w = 0;
        for (int i = from; i < to; i++) w += mW[i];
        return w;
    }
    private boolean sameLocale(Run a, Run b) { return a.locale == b.locale || a.locale != null && a.locale.equals(b.locale); }

    /* ---- each line as long as it can be */

    private final class Greedy {
        private final float[] mTabs;
        private final float mTab;
        private final boolean mHyphens;
        private double mLine, mSum, mLimit = mLimits.at(0) + NEARLY;
        private int mStartEdit, mPrev = -1;
        private double mLineAtPrev, mSumAtPrev;
        private boolean mPrevInAddress;
        private LineWords mWords;
        private Run mRun;
        private int mRunStart;

        Greedy(float[] tabs, float tab, boolean hyphens) { mTabs = tabs; mTab = tab; mHyphens = hyphens; }

        private int lineStart() { return lines == 0 ? 0 : ends[lines - 1]; }
        private void breakAt(int at, double width, double restLine, double restSum, int endEdit, int startEdit) {
            int flag = mStartEdit << 3 | endEdit;
            for (int i = lineStart(); i < at; i++) if (mText[i] == '\t') { flag |= TAB; break; }
            add(at, width, flag);
            mLimit = mLimits.at(lines) + NEARLY;
            mLine = restLine;
            mSum = restSum;
            mStartEdit = startEdit;
            mPrev = -1;
            mLineAtPrev = mSumAtPrev = 0;
            mPrevInAddress = false;
        }
        private double nextTab(double at) {
            if (mTabs != null) for (float t : mTabs) if (t > at) return t;
            return mTab > 0 ? Math.floor(at / mTab + 1) * mTab : at;
        }
        void process() {
            int next = 0, start = 0;
            for (int r = 0; r < mRunCount; start = mRuns[r++].end) {
                mRun = mRuns[r];
                mRunStart = start;
                if (mWords == null || !sameLocale(mRun, mRuns[r - 1])) {
                    if (mWords != null) mWords.done();
                    mWords = LineWords.of(mText, mRun.locale);
                    do next = mWords.next(); while (next >= 0 && next <= start);
                }
                for (int i = start; i < mRun.end; i++) {
                    final char c = mText[i];
                    if (c == '\t') mLine = mSum = nextTab(mSum);
                    else {
                        mSum += mW[i];
                        if (!isLineEndSpace(c)) mLine = mSum;
                    }
                    if (i + 1 == next) {
                        if (!mRun.replaced || next == mRun.end) word(next);
                        next = mWords.next();
                    }
                }
            }
            if (lineStart() != mText.length && mPrev >= 0) breakAt(mPrev, mLine, 0, 0, 0, 0);
            mWords.done();
        }
        /* A word ends at `at`: the lines that end before it. */
        private void word(int at) {
            while (mLine > mLimit) {
                final int from = lineStart();
                if (mPrev >= 0) breakAt(mPrev, mLineAtPrev, mLine - mSumAtPrev, mSum - mSumAtPrev, 0, 0);
                else if (mHyphens && !mRun.replaced && hyphenated(from, at)) continue;
                else if (byCharacters(from, at)) return;
            }
            final boolean inAddress = mWords.inAddress();
            if (mPrev < 0 || mPrevInAddress || !inAddress) {
                mPrev = at;
                mLineAtPrev = mLine;
                mSumAtPrev = mSum;
                mPrevInAddress = inAddress;
            }
        }
        /* The line ends at the last hyphen up to which it fits, and so do those after it. */
        private boolean hyphenated(int from, int at) {
            final int start = mWords.wordStart(), end = mWords.wordEnd();
            if (from < mRunStart || at > mRun.end || start < from || end > at || !hyphenates(mText, start, end)) return false;
            int prev = -1;
            double prevWidth = 0;
            for (int i = start + 1; i < end; i++) {
                final byte kind = kind(start, i);
                if (kind == NO_BREAK) continue;
                final double width = sum(from, i) + (endEdit(kind) != 0 ? mRun.hyphen : 0);
                if (width <= mLimit) { prev = i; prevWidth = width; continue; }
                if (prev < 0) byCharacters(from, at);
                else breakAtHyphen(start, prev, prevWidth, at);
                if (mLine <= mLimit) return true;
                i = from = lineStart();
                prev = -1;
            }
            if (prev < 0) byCharacters(from, at); else breakAtHyphen(start, prev, prevWidth, at);
            return true;
        }
        private void breakAtHyphen(int start, int i, double width, int at) {
            final byte kind = kind(start, i);
            final double rest = sum(i, at);
            breakAt(i, width, rest - (mSum - mLine), rest, endEdit(kind), startEdit(kind));
        }
        /* The line ends after the last character of its own that fits, one at least; true where all is on it. */
        private boolean byCharacters(int from, int to) {
            double width = mW[from];
            for (int i = from + 1; i < to; i++) {
                final float w = mW[i];
                if (w == 0) continue;
                if (width + w > mLimit) {
                    breakAt(i, width, mLine - width, mSum - width, 0, 0);
                    return false;
                }
                width += w;
            }
            breakAt(to, mLine, 0, 0, 0, 0);
            return true;
        }
    }

    /* ---- all lines together as even as they can be */

    private static final float OVERFULL = 1e12f, DESPERATE = 1e10f;

    private final class Even {
        private final boolean mBalanced, mJustified;
        private final int mHyphenation;
        /* The places where a line may end: how wide the text is up to there where it goes on, and where it does not; the spaces in both; what an end there costs. */
        private int n;
        private int[] mAt = new int[32], mPreSpaces = new int[32], mPostSpaces = new int[32];
        private double[] mPre = new double[32], mPost = new double[32];
        private float[] mCost = new float[32];
        private byte[] mKind = new byte[32];
        private float mLineCost, mSpace;

        Even(boolean balanced, int hyphenation, boolean justified) { mBalanced = balanced; mHyphenation = hyphenation; mJustified = justified; }

        private void place(int at, double pre, double post, float cost, int preSpaces, int postSpaces, byte kind) {
            if (n == mAt.length) {
                final int more = n * 2;
                mAt = Arrays.copyOf(mAt, more);
                mPreSpaces = Arrays.copyOf(mPreSpaces, more);
                mPostSpaces = Arrays.copyOf(mPostSpaces, more);
                mPre = Arrays.copyOf(mPre, more);
                mPost = Arrays.copyOf(mPost, more);
                mCost = Arrays.copyOf(mCost, more);
                mKind = Arrays.copyOf(mKind, more);
            }
            mAt[n] = at;
            mPre[n] = pre;
            mPost[n] = post;
            mCost[n] = cost;
            mPreSpaces[n] = preSpaces;
            mPostSpaces[n] = postSpaces;
            mKind[n++] = kind;
        }

        private void places() {
            final double least = mLimits.least() + NEARLY;
            LineWords words = null;
            int next = 0, prev = 0, start = 0, spaces = 0, spacesWithin = 0;
            double sum = 0, within = 0, sumAtPrev = 0;
            place(0, 0, 0, 0, 0, 0, NO_BREAK);
            for (int r = 0; r < mRunCount; start = mRuns[r++].end) {
                final Run run = mRuns[r];
                float cost = 0;
                if (!run.replaced) {
                    cost = (float) (0.5 * run.em * mLimits.at(0));
                    if (mHyphenation == 1) cost *= 4;
                    if (mJustified) cost *= 0.25f; else mLineCost = Math.max(mLineCost, cost * 2);
                }
                if (words == null || !sameLocale(run, mRuns[r - 1])) {
                    if (words != null) words.done();
                    words = LineWords.of(mText, run.locale);
                    do next = words.next(); while (next >= 0 && next <= start);
                }
                for (int i = start; i < run.end; i++) {
                    final char c = mText[i];
                    if (i == next) {
                        if (!run.replaced || i + 1 == run.end) { prev = next; sumAtPrev = sum; }
                        next = words.next();
                    }
                    if (c == ' ' || c == 0xA0) { spaces++; mSpace = mW[i]; }
                    sum += mW[i];
                    if (!isLineEndSpace(c)) { spacesWithin = spaces; within = sum; }
                    if (i + 1 != next) continue;
                    inWord(words, run, prev, next, within - sumAtPrev > least, sum, sumAtPrev, cost, spacesWithin);
                    /* (None within what a ReplacementSpan stands for.) */
                    if (!run.replaced || next == run.end || mW[next] > 0) place(next, sum, within, words.inAddress() ? cost : 0, spaces, spacesWithin, NO_BREAK);
                }
            }
            if (words != null) words.done();
        }
        /* The places within a word: at its hyphens; and, where it is wider than a line, before each of its characters. */
        private void inWord(LineWords words, Run run, int from, int to, boolean desperate, double sum, double sumAtPrev, float cost, int spaces) {
            boolean hyphens = false;
            int start = 0, end = 0;
            if (mHyphenation != 0 && !run.replaced && hyphenates(mText, from, to)) {
                start = words.wordStart();
                end = words.wordEnd();
                hyphens = start >= from && end <= to && start < end;
            }
            if (!hyphens && !desperate) return;
            double w = mW[from];
            for (int i = from + 1; i < to; i++) {
                if (desperate && mW[i] != 0) place(i, sumAtPrev + w, sumAtPrev + w, DESPERATE, spaces, spaces, NO_HYPHEN);
                if (hyphens && i > start && i < end) {
                    final byte kind = kind(start, i);
                    if (kind != NO_BREAK) place(i, sum - sum(i, to), sumAtPrev + w + (endEdit(kind) != 0 ? run.hyphen : 0), cost, spaces, spaces, kind);
                }
                w += mW[i];
            }
        }

        void process() {
            places();
            final double shrinks = mJustified ? mSpace / 3 : 0;
            final float[] score = new float[n];
            final int[] before = new int[n], line = new int[n];
            int active = 0;
            for (int i = 1; i < n; i++) {
                final boolean last = i == n - 1;
                float best = Float.MAX_VALUE;
                int bestBefore = 0, lineOf = line[active];
                double width = mLimits.at(lineOf), left = mPost[i] - width;
                double hope = 0;
                for (int j = active; j < i; j++) {
                    if (line[j] != lineOf) {
                        final double now = mLimits.at(line[j]);
                        if (now != width) { width = now; left = mPost[i] - width; hope = 0; }
                        lineOf = line[j];
                    }
                    if (score[j] + hope >= best) continue;
                    double over = mPre[j] - left;               /* what the line from j to i leaves free */
                    if (over < 0 && over >= -NEARLY) over = 0;
                    double cost, more = 0;
                    if ((last || !mJustified) && over < 0) cost = OVERFULL;
                    else if (last && !mBalanced) { cost = 0; more = 4 * mCost[j]; }
                    else {
                        cost = over * over;
                        if (over < 0) cost = -over < shrinks * (mPostSpaces[i] - mPreSpaces[j]) ? cost * 4 : OVERFULL;
                    }
                    if (over < 0) active = j + 1; else hope = cost;
                    final float all = (float) (score[j] + cost + more);
                    if (all <= best) { best = all; bestBefore = j; }
                }
                score[i] = best + mCost[i] + mLineCost;
                before[i] = bestBefore;
                line[i] = line[bestBefore] + 1;
            }
            /* From the end back. */
            int k = line[n - 1];
            ends = new int[k];
            flags = new int[k];
            widths = new float[k];
            lines = k;
            for (int i = n - 1; i > 0; i = before[i]) {
                final int from = before[i];
                k--;
                ends[k] = mAt[i];
                widths[k] = (float) (mPost[i] - mPre[from]);
                flags[k] = startEdit(mKind[from]) << 3 | endEdit(mKind[i]);
            }
        }
    }
}
