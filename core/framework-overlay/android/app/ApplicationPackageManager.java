// Megler: a class the framework did not have (core/framework-overlay; tools/build-framework.sh adds it). Android's hidden class of the PackageManager every Context gives, which
// apps name (Class.forName("android.app.ApplicationPackageManager")) to read or change its field mPM, the package service's interface it asks: Find the Cat 2 did not find it
// (megler-reports' 318). What it answers is android.content.pm.PackageManager's, which here is no abstract class.
package android.app;

import android.content.pm.IPackageManager;
import android.content.pm.PackageManager;

public class ApplicationPackageManager extends PackageManager {
    private final android.content.Context mContext;
    private final IPackageManager mPM;

    protected ApplicationPackageManager(android.content.Context context, IPackageManager pm) {
        mContext = context;
        mPM = pm;
    }

    /** Megler: the process's one (PackageManager.self). */
    public static PackageManager meglerMake() { return new ApplicationPackageManager(megler.ContextImpl.app(), ActivityThread.getPackageManager()); }
}
