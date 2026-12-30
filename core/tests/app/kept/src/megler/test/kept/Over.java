package megler.test.kept;

/** A page that does not hide the one under it. */
public class Over extends Page {
    @Override String typed() { return "typed into the one over"; }
    @Override String name() { return "over"; }
}
