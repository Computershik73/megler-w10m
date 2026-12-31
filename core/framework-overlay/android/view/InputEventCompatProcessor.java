// Megler: a class the framework did not have (core/framework-overlay; tools/build-framework.sh adds it). Android's hidden one that changes an event for an app made for an older Android, and the default of
// it, which changes none. Nothing here asks it; an app that puts one of its own in its place extends it (android.view.ViewRootImpl: Kuaishou's).
package android.view;

import android.content.Context;
import java.util.List;

public class InputEventCompatProcessor {
    protected Context mContext;
    protected int mTargetSdkVersion;

    public InputEventCompatProcessor(Context context) {
        mContext = context;
        mTargetSdkVersion = context.getApplicationInfo().targetSdkVersion;
    }
    /** The events `event` is given as; null: as it is. */
    public List<InputEvent> processInputEventForCompatibility(InputEvent event) { return null; }
    /** The event as it is told to have been taken; null: not at all. */
    public InputEvent processInputEventBeforeFinish(InputEvent event) { return event; }
}
