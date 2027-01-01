// Added by the overlay (tools/build-framework.sh): android.view.IWindowManager, the window manager's hidden binder interface, as
// android.app.IActivityManager is here: a type with no method, which Android 9's own takes the place of for an app of the
// platform's (mg_dvm_fill_empty_interfaces). WindowManagerGlobal.getWindowManagerService names it.
package android.view;

public interface IWindowManager extends android.os.IInterface {
}
