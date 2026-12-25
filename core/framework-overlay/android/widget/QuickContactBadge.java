package android.widget;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.util.AttributeSet;
import android.view.View;

/**
 * Megler: a contact's picture that opens the contact when it is pressed, as Android's: with the theme's mark over it while it has one to open, known by its place, an
 * address or a number.
 */
public class QuickContactBadge extends ImageView implements View.OnClickListener {
    private Uri mContact;
    /* (What the contact is to be looked for by, mailto: or tel:, where its place is not known.) */
    private Uri mBy;

    private Bundle mExtras;
    private Drawable mOverlay, mDefault;
    private String mPrioritizedMimeType;
    protected String[] mExcludeMimes;
    public QuickContactBadge(Context c) { this(c, null); }
    public QuickContactBadge(Context c, AttributeSet attrs) { this(c, attrs, 0); }
    public QuickContactBadge(Context c, AttributeSet attrs, int defStyleAttr) { this(c, attrs, defStyleAttr, 0); }
    public QuickContactBadge(Context c, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(c, attrs, defStyleAttr, defStyleRes);
        /* (The platform's own attribute, quickContactBadgeOverlay.) */
        final TypedArray a = c.obtainStyledAttributes(new int[] { 0x011100ac });
        mOverlay = a.getDrawable(0);
        a.recycle();
        setOnClickListener(this);
    }
    @Override protected void drawableStateChanged() {
        super.drawableStateChanged();
        if (mOverlay != null && mOverlay.isStateful() && mOverlay.setState(getDrawableState())) invalidate();
    }
    @Override public void drawableHotspotChanged(float x, float y) {
        super.drawableHotspotChanged(x, y);
        if (mOverlay != null) mOverlay.setHotspot(x, y);
    }
    @Override protected boolean verifyDrawable(Drawable d) { return d == mOverlay || super.verifyDrawable(d); }
    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        if (!isEnabled() || mOverlay == null || mOverlay.getIntrinsicWidth() == 0 || mOverlay.getIntrinsicHeight() == 0) return;
        mOverlay.setBounds(0, 0, getWidth(), getHeight());
        final int save = c.save();
        c.translate(getPaddingLeft(), getPaddingTop());
        mOverlay.draw(c);
        c.restoreToCount(save);
    }
    public void setOverlay(Drawable overlay) {
        mOverlay = overlay;
        invalidate();
    }
    public void setMode(int size) {}
    public void setPrioritizedMimeType(String type) { mPrioritizedMimeType = type; }
    public void setExcludeMimes(String[] types) { mExcludeMimes = types; }
    public void setImageToDefault() {
        if (mDefault == null) mDefault = getContext().getDrawable(megler.IR.drawable.ic_contact_picture);
        setImageDrawable(mDefault);
    }
    private void assign(Uri contact, Uri by, Bundle extras) {
        mContact = contact;
        mBy = by;
        mExtras = extras;
        setEnabled(contact != null || by != null);
    }
    public void assignContactUri(Uri contact) { assign(contact, null, null); }
    public void assignContactFromEmail(String address, boolean lazyLookup) { assignContactFromEmail(address, lazyLookup, null); }
    public void assignContactFromEmail(String address, boolean lazyLookup, Bundle extras) {
        assign(null, address == null ? null : Uri.fromParts("mailto", address, null), extras);
    }
    public void assignContactFromPhone(String number, boolean lazyLookup) { assignContactFromPhone(number, lazyLookup, null); }
    public void assignContactFromPhone(String number, boolean lazyLookup, Bundle extras) {
        assign(null, number == null ? null : Uri.fromParts("tel", number, null), extras);
    }
    @Override public void onClick(View v) {
        try {
            if (mContact != null) {
                android.provider.ContactsContract.QuickContact.showQuickContact(getContext(), this, mContact, mExcludeMimes, mPrioritizedMimeType);
            } else if (mBy != null) {
                final Intent i = new Intent("com.android.contacts.action.SHOW_OR_CREATE_CONTACT", mBy);
                if (mExtras != null) i.putExtras(mExtras);
                getContext().startActivity(i);
            }
        } catch (ActivityNotFoundException e) {
            /* (No contacts app is there: as on an Android without one.) */
            android.util.Log.w("QuickContactBadge", "no app shows " + (mContact != null ? "a contact" : "or makes a contact"));
        }
    }
    @Override public CharSequence getAccessibilityClassName() { return QuickContactBadge.class.getName(); }
}
