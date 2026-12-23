package megler.test.splits.more;

import megler.test.splits.extra.Extra;

/** Code of the feature split "more", which uses that of the split "extra" before it. */
public final class More {
    private More() {}

    public static String hello() { return "the more split says " + Extra.hello(); }
}
