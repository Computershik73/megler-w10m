/*
 * Copyright (C) 2010 The Android Open Source Project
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

package android.graphics.text;

import android.graphics.Paint;
import android.graphics.Rect;
import android.util.Log;

import com.android.internal.util.Preconditions;

import megler.LineBreaks;

import java.util.Arrays;
import java.util.Objects;

/**
 * Result of text shaping of the single paragraph string.
 *
 * <p>
 * <pre>
 * <code>
 * Paint paint = new Paint();
 * Paint bigPaint = new Paint();
 * bigPaint.setTextSize(paint.getTextSize() * 2.0);
 * String text = "Hello, Android.";
 * MeasuredText mt = new MeasuredText.Builder(text.toCharArray())
 *      .appendStyleRun(paint, 7, false)  // Use paint for "Hello, "
 *      .appendStyleRun(bigPaint, 8, false)  // Use bigPaint for "Android."
 *      .build();
 * </code>
 * </pre>
 * </p>
 */
//
// Megler: what Android's class has minikin keep in native code is here: how far each char goes on, as the paint measures it,
// and of each run its font's measures and what megler.LineBreaks needs of it to break the lines.
public class MeasuredText {
    private static final String TAG = "MeasuredText";

    private final char[] mChars;
    private final int mTop;
    private final int mBottom;
    private final boolean mComputeHyphenation;
    private final boolean mComputeLayout;
    /* Megler: each char's advance, 0 for one that is of the glyph before it; and the runs. */
    final float[] mWidths;
    final LineBreaks.Run[] mRuns;
    final int mRunCount;
    private final int[] mAscents, mDescents;
    private final Paint[] mPaints;      /* where the text may be asked what it covers (getBounds), else null */

    // Use builder instead.
    private MeasuredText(Builder b, int top, int bottom) {
        mChars = b.mText;
        mTop = top;
        mBottom = bottom;
        mComputeHyphenation = b.mComputeHyphenation;
        mComputeLayout = b.mComputeLayout;
        mWidths = b.mWidths;
        mRuns = b.mRuns;
        mRunCount = b.mRunCount;
        mAscents = b.mAscents;
        mDescents = b.mDescents;
        mPaints = b.mPaints;
    }

    /**
     * Returns the characters in the paragraph used to compute this MeasuredText instance.
     * @hide
     */
    public char[] getChars() {
        return mChars;
    }

    /**
     * Returns the width of a given range.
     *
     * @param start an inclusive start index of the range
     * @param end an exclusive end index of the range
     */
    public float getWidth(
            int start, int end) {
        Preconditions.checkArgument(0 <= start && start <= mChars.length,
                "start(%d) must be 0 <= start <= %d", start, mChars.length);
        Preconditions.checkArgument(0 <= end && end <= mChars.length,
                "end(%d) must be 0 <= end <= %d", end, mChars.length);
        Preconditions.checkArgument(start <= end,
                "start(%d) is larger than end(%d)", start, end);
        float width = 0;
        for (int i = start; i < end; i++) width += mWidths[i];
        return width;
    }

    /**
     * Returns a memory usage of the native object.
     *
     * @hide
     */
    public int getMemoryUsage() {
        return 48 + mChars.length * (2 + 4) + mRunCount * 48;
    }

    /**
     * Retrieves the boundary box of the given range
     *
     * @param start an inclusive start index of the range
     * @param end an exclusive end index of the range
     * @param rect an output parameter
     */
    public void getBounds(int start, int end,
            Rect rect) {
        Preconditions.checkArgument(0 <= start && start <= mChars.length,
                "start(%d) must be 0 <= start <= %d", start, mChars.length);
        Preconditions.checkArgument(0 <= end && end <= mChars.length,
                "end(%d) must be 0 <= end <= %d", end, mChars.length);
        Preconditions.checkArgument(start <= end,
                "start(%d) is larger than end(%d)", start, end);
        Preconditions.checkNotNull(rect);
        rect.setEmpty();
        if (mPaints == null) return;
        final Rect one = new Rect();
        float at = 0;
        for (int r = 0, from = 0; r < mRunCount && from < end; from = mRuns[r++].end) {
            final int a = Math.max(from, start), b = Math.min(mRuns[r].end, end);
            if (a >= b) continue;
            if (mPaints[r] != null) {
                mPaints[r].getTextBounds(mChars, a, b - a, one);
                if (!one.isEmpty()) {
                    one.offset(Math.round(at), 0);
                    rect.union(one);
                }
            }
            for (int i = a; i < b; i++) at += mWidths[i];
        }
    }

    /**
     * Retrieves the font metrics of the given range
     *
     * @param start an inclusive start index of the range
     * @param end an exclusive end index of the range
     * @param outMetrics an output metrics object
     */
    public void getFontMetricsInt(int start, int end,
            Paint.FontMetricsInt outMetrics) {
        Preconditions.checkArgument(0 <= start && start <= mChars.length,
                "start(%d) must be 0 <= start <= %d", start, mChars.length);
        Preconditions.checkArgument(0 <= end && end <= mChars.length,
                "end(%d) must be 0 <= end <= %d", end, mChars.length);
        Preconditions.checkArgument(start <= end,
                "start(%d) is larger than end(%d)", start, end);
        Objects.requireNonNull(outMetrics);

        outMetrics.ascent = extent(mAscents, start, end);
        outMetrics.descent = extent(mDescents, start, end);
        outMetrics.top = Math.min(outMetrics.ascent, mTop);
        outMetrics.bottom = Math.max(outMetrics.descent, mBottom);
    }

    /**
     * Returns the width of the character at the given offset.
     *
     * @param offset an offset of the character.
     */
    public float getCharWidthAt(int offset) {
        Preconditions.checkArgument(0 <= offset && offset < mChars.length,
                "offset(%d) is larger than text length %d" + offset, mChars.length);
        return mWidths[offset];
    }

    /**
     * Returns a native pointer of the underlying native object.
     *
     * @hide
     */
    public long getNativePtr() {
        return 0;   // Megler: there is none.
    }

    /* Megler: the highest ascent, or the lowest descent, of the fonts of a piece of the text. */
    int extent(int[] of, int start, int end) {
        int most = 0;
        for (int r = 0, from = 0; r < mRunCount && from < end; from = mRuns[r++].end) {
            if (mRuns[r].end > start) most = of == mAscents ? Math.min(most, of[r]) : Math.max(most, of[r]);
        }
        return most;
    }
    int ascent(int start, int end) { return extent(mAscents, start, end); }
    int descent(int start, int end) { return extent(mDescents, start, end); }

    /**
     * Helper class for creating a {@link MeasuredText}.
     * <p>
     * <pre>
     * <code>
     * Paint paint = new Paint();
     * String text = "Hello, Android.";
     * MeasuredText mt = new MeasuredText.Builder(text.toCharArray())
     *      .appendStyleRun(paint, text.length, false)
     *      .build();
     * </code>
     * </pre>
     * </p>
     *
     * Note: The appendStyle and appendReplacementRun should be called to cover the text length.
     */
    public static final class Builder {
        /* (A long run is measured piece by piece, from one space to another: a shell lays each piece out as a whole, which takes it the longer the
           more there is in it -- a page's source, an answer of a server's without a line's end.) */
        private static final int PIECE = 1024;

        private boolean mBuilt;
        private float[] mWidths;
        private LineBreaks.Run[] mRuns = new LineBreaks.Run[1];
        private int[] mAscents = new int[1], mDescents = new int[1];
        private Paint[] mPaints;
        private int mRunCount;

        private final char[] mText;
        private boolean mComputeHyphenation = false;
        private boolean mComputeLayout = true;
        private boolean mComputeBounds = true;
        private int mCurrentOffset = 0;
        private MeasuredText mHintMt = null;
        private int mTop = 0;
        private int mBottom = 0;
        private Paint.FontMetricsInt mCachedMetrics = new Paint.FontMetricsInt();

        /**
         * Construct a builder.
         *
         * The MeasuredText returned by build method will hold a reference of the text. Developer is
         * not supposed to modify the text.
         *
         * @param text a text
         */
        public Builder(char[] text) {
            Preconditions.checkNotNull(text);
            mText = text;
            mWidths = new float[mText.length];
        }

        /**
         * Construct a builder with existing MeasuredText.
         *
         * The MeasuredText returned by build method will hold a reference of the text. Developer is
         * not supposed to modify the text.
         *
         * @param text a text
         */
        public Builder(MeasuredText text) {
            Preconditions.checkNotNull(text);
            mText = text.mChars;
            mWidths = new float[mText.length];
            if (!text.mComputeLayout) {
                throw new IllegalArgumentException(
                    "The input MeasuredText must not be created with setComputeLayout(false).");
            }
            mComputeHyphenation = text.mComputeHyphenation;
            mComputeLayout = text.mComputeLayout;
            mHintMt = text;
        }

        /**
         * Apply styles to the given length.
         *
         * Keeps an internal offset which increases at every append. The initial value for this
         * offset is zero. After the style is applied the internal offset is moved to {@code offset
         * + length}, and next call will start from this new position.
         *
         * @param paint a paint
         * @param length a length to be applied with a given paint, can not exceed the length of the
         *               text
         * @param isRtl true if the text is in RTL context, otherwise false.
         */
        public Builder appendStyleRun(Paint paint, int length,
                boolean isRtl) {
            return appendStyleRun(paint, null, length, isRtl);
        }

        /**
         * Apply styles to the given length.
         *
         * Keeps an internal offset which increases at every append. The initial value for this
         * offset is zero. After the style is applied the internal offset is moved to {@code offset
         * + length}, and next call will start from this new position.
         *
         * @param paint a paint
         * @param lineBreakConfig a line break configuration.
         * @param length a length to be applied with a given paint, can not exceed the length of the
         *               text
         * @param isRtl true if the text is in RTL context, otherwise false.
         */
        public Builder appendStyleRun(Paint paint,
                LineBreakConfig lineBreakConfig, int length,
                boolean isRtl) {
            Preconditions.checkNotNull(paint);
            Preconditions.checkArgument(length > 0, "length can not be negative");
            final int end = mCurrentOffset + length;
            Preconditions.checkArgument(end <= mText.length, "Style exceeds the text length");
            paint.getFontMetricsInt(mCachedMetrics);
            final LineBreaks.Run run = addRun(end, paint, mCachedMetrics.ascent, mCachedMetrics.descent);
            run.rtl = isRtl;
            run.em = paint.getTextSize() * paint.getTextScaleX();
            run.locale = paint.getTextLocale();
            for (int i = mCurrentOffset; i < end; i++) {
                if (mText[i] == 0x00AD) {
                    run.hyphen = paint.measureText("-");
                    break;
                }
            }
            measure(paint, mCurrentOffset, end, isRtl);
            mCurrentOffset = end;

            mTop = Math.min(mTop, mCachedMetrics.top);
            mBottom = Math.max(mBottom, mCachedMetrics.bottom);
            return this;
        }

        /**
         * Used to inform the text layout that the given length is replaced with the object of given
         * width.
         *
         * Keeps an internal offset which increases at every append. The initial value for this
         * offset is zero. After the style is applied the internal offset is moved to {@code offset
         * + length}, and next call will start from this new position.
         *
         * Informs the layout engine that the given length should not be processed, instead the
         * provided width should be used for calculating the width of that range.
         *
         * @param length a length to be replaced with the object, can not exceed the length of the
         *               text
         * @param width a replacement width of the range
         */
        public Builder appendReplacementRun(Paint paint,
                int length, float width) {
            Preconditions.checkArgument(length > 0, "length can not be negative");
            final int end = mCurrentOffset + length;
            Preconditions.checkArgument(end <= mText.length, "Replacement exceeds the text length");
            addRun(end, null, 0, 0).replaced = true;
            mWidths[mCurrentOffset] = width;
            mCurrentOffset = end;
            return this;
        }

        private LineBreaks.Run addRun(int end, Paint paint, int ascent, int descent) {
            final int n = mRunCount++;
            if (n == mRuns.length) {
                mRuns = Arrays.copyOf(mRuns, n * 2);
                mAscents = Arrays.copyOf(mAscents, n * 2);
                mDescents = Arrays.copyOf(mDescents, n * 2);
            }
            final LineBreaks.Run run = mRuns[n] = new LineBreaks.Run();
            run.end = end;
            mAscents[n] = ascent;
            mDescents[n] = descent;
            // (The paint is its user's, who goes on changing it from run to run.)
            if (mComputeLayout || mComputeBounds) {
                if (mPaints == null || mPaints.length < mRuns.length) {
                    mPaints = mPaints == null ? new Paint[mRuns.length] : Arrays.copyOf(mPaints, mRuns.length);
                }
                mPaints[n] = paint == null ? null : new Paint(paint);
            }
            return run;
        }
        private void measure(Paint paint, int start, int end, boolean isRtl) {
            while (end - start > PIECE) {
                int cut = start + PIECE;
                while (cut > start + PIECE / 2 && mText[cut - 1] != ' ') cut--;
                if (mText[cut - 1] != ' ') {
                    cut = start + PIECE;
                    while (cut < end && isJoined(mText[cut])) cut++;
                }
                paint.getTextRunAdvances(mText, start, cut - start, start, cut - start, isRtl, mWidths, start);
                start = cut;
            }
            if (end > start) paint.getTextRunAdvances(mText, start, end - start, start, end - start, isRtl, mWidths, start);
        }
        private static boolean isJoined(char c) {
            if (c < 0x300) return false;
            final int type = Character.getType(c);
            return Character.isLowSurrogate(c) || c == 0x200D || type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK
                    || type == Character.COMBINING_SPACING_MARK;
        }

        /**
         * By passing true to this method, the build method will compute all possible hyphenation
         * pieces as well.
         *
         * If you don't want to use automatic hyphenation, you can pass false to this method and
         * save the computation time of hyphenation. The default value is false.
         *
         * Even if you pass false to this method, you can still enable automatic hyphenation of
         * LineBreaker but line break computation becomes slower.
         *
         * @deprecated use setComputeHyphenation(int) instead.
         *
         * @param computeHyphenation true if you want to use automatic hyphenations.
         */
        public @Deprecated Builder setComputeHyphenation(boolean computeHyphenation) {
            setComputeHyphenation(
                    computeHyphenation ? HYPHENATION_MODE_NORMAL : HYPHENATION_MODE_NONE);
            return this;
        }

        /**
         *　A value for hyphenation calculation mode.
         *
         * This value indicates that no hyphenation points are calculated.
         */
        public static final int HYPHENATION_MODE_NONE = 0;

        /**
         *　A value for hyphenation calculation mode.
         *
         * This value indicates that hyphenation points are calculated.
         */
        public static final int HYPHENATION_MODE_NORMAL = 1;

        /**
         *　A value for hyphenation calculation mode.
         *
         * This value indicates that hyphenation points are calculated with faster algorithm. This
         * algorithm measures text width with ignoring the context of hyphen character shaping, e.g.
         * kerning.
         */
        public static final int HYPHENATION_MODE_FAST = 2;

        /**
         * By passing true to this method, the build method will calculate hyphenation break
         * points faster with ignoring some typographic features, e.g. kerning.
         *
         * {@link #HYPHENATION_MODE_NONE} is by default.
         *
         * @param mode a hyphenation mode.
         */
        public Builder setComputeHyphenation(int mode) {
            switch (mode) {
                case HYPHENATION_MODE_NONE:
                    mComputeHyphenation = false;
                    break;
                case HYPHENATION_MODE_NORMAL:
                    mComputeHyphenation = true;
                    break;
                case HYPHENATION_MODE_FAST:
                    mComputeHyphenation = true;
                    break;
                default:
                    Log.e(TAG, "Unknown hyphenation mode: " + mode);
                    mComputeHyphenation = false;
                    break;
            }
            return this;
        }

        /**
         * By passing true to this method, the build method will compute all full layout
         * information.
         *
         * If you don't use {@link MeasuredText#getBounds(int,int,android.graphics.Rect)}, you can
         * pass false to this method and save the memory spaces. The default value is true.
         *
         * Even if you pass false to this method, you can still call getBounds but it becomes
         * slower.
         *
         * @param computeLayout true if you want to retrieve full layout info, e.g. bbox.
         */
        public Builder setComputeLayout(boolean computeLayout) {
            mComputeLayout = computeLayout;
            return this;
        }

        /**
         * Hidden API that tells whether the text will be asked for its bounding box as well.
         * Different from {@link #setComputeLayout(boolean)}, the result bounding box is not stored
         * into MeasuredText instance. Just warm up the global word cache entry.
         *
         * @hide
         * @param computeBounds
         * @return
         */
        public Builder setComputeBounds(boolean computeBounds) {
            mComputeBounds = computeBounds;
            return this;
        }

        /**
         * Creates a MeasuredText.
         *
         * Once you called build() method, you can't reuse the Builder class again.
         * @throws IllegalStateException if this Builder is reused.
         * @throws IllegalStateException if the whole text is not covered by one or more runs (style
         *                               or replacement)
         */
        public MeasuredText build() {
            ensureNativePtrNoReuse();
            if (mCurrentOffset != mText.length) {
                throw new IllegalStateException("Style info has not been provided for all text.");
            }
            if (mHintMt != null && mHintMt.mComputeHyphenation != mComputeHyphenation) {
                throw new IllegalArgumentException(
                        "The hyphenation configuration is different from given hint MeasuredText");
            }
            mBuilt = true;
            return new MeasuredText(this, mTop, mBottom);
        }

        /**
         * Ensures that it is built once.
         *
         * <p/> This is a method by itself to help increase testability - eg. Robolectric might want
         * to override the validation behavior in test environment.
         */
        private void ensureNativePtrNoReuse() {
            if (mBuilt) {
                throw new IllegalStateException("Builder can not be reused.");
            }
        }
    }
}
