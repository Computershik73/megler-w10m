package android.hardware.location;

/**
 * The manager of the context hubs (low-power sensor processors), as Android's system API names it. A Megler phone has none, and
 * Context.getSystemService gives none, as on an Android phone without one: the class, its old callback and the message that
 * takes are here to be named. Google Play services' location service has a subclass of the callback, which it loads as it
 * starts: without them its threads "FlpThread" and "GoogleLocationService" ended on NoClassDefFoundError in every app that uses
 * their fused location (HP Elite x3, 0.1.0.972: Telegram, TikTok Lite, the Play Store, Google's own app).
 */
public final class ContextHubManager {
    private ContextHubManager() {}

    /** What Android 9 deprecated for ContextHubClientCallback: told of a hub's messages, which none sends here. */
    @Deprecated
    public abstract static class Callback {
        protected Callback() {}
        public abstract void onMessageReceipt(int hubHandle, int nanoAppHandle, ContextHubMessage message);
    }
}
