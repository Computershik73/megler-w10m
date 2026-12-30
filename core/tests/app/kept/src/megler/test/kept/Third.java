package megler.test.kept;

/** What another app asks for: over the pages the task has. */
public class Third extends Page {
    @Override String typed() { return "typed into the third"; }
    @Override String name() { return "third"; }
    @Override protected void onResume() {
        super.onResume();
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(this::finish, 300);
    }
}
