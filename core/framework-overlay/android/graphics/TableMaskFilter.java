package android.graphics;

/** What is to be done with a mask's alpha before it is drawn, by a table. Megler: kept, not done: what is drawn through it is drawn as it is. */
public class TableMaskFilter extends MaskFilter {
    public TableMaskFilter(byte[] table) {
        if (table.length < 256) throw new RuntimeException("table.length must be >= 256");
    }
    private TableMaskFilter() {}
    public static TableMaskFilter CreateClipTable(int min, int max) { return new TableMaskFilter(); }
    public static TableMaskFilter CreateGammaTable(float gamma) { return new TableMaskFilter(); }
}
