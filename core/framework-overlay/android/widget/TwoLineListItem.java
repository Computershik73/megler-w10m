package android.widget;

import android.content.Context;
import android.util.AttributeSet;

/** Megler: a row that knows the two texts in it, android.R.id.text1 and text2, as Android's. */
@Deprecated
public class TwoLineListItem extends RelativeLayout {
    private TextView mText1, mText2;
    public TwoLineListItem(Context c) { this(c, null, 0); }
    public TwoLineListItem(Context c, AttributeSet attrs) { this(c, attrs, 0); }
    public TwoLineListItem(Context c, AttributeSet attrs, int defStyleAttr) { this(c, attrs, defStyleAttr, 0); }
    public TwoLineListItem(Context c, AttributeSet attrs, int defStyleAttr, int defStyleRes) { super(c, attrs, defStyleAttr, defStyleRes); }
    @Override protected void onFinishInflate() {
        super.onFinishInflate();
        mText1 = findViewById(android.R.id.text1);
        mText2 = findViewById(android.R.id.text2);
    }
    public TextView getText1() { return mText1; }
    public TextView getText2() { return mText2; }
    @Override public CharSequence getAccessibilityClassName() { return TwoLineListItem.class.getName(); }
}
