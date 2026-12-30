// Overlay: android.media.RouteDiscoveryPreference, in place of the generated stub (core/framework/gen-src), for the overlay of MediaRouter2: what an app looks for of routes.
// EMPTY was null, and the builders that copy one or join several gave an empty one.
package android.media;

@SuppressWarnings({"unchecked", "rawtypes", "deprecation"})
public final class RouteDiscoveryPreference implements android.os.Parcelable {
    private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
    public static final android.os.Parcelable.Creator CREATOR = megler.Parcels.kept(android.media.RouteDiscoveryPreference.class);
    public static android.media.RouteDiscoveryPreference EMPTY = new Builder(new java.util.ArrayList(), false).build();
    public int describeContents() { return 0; }
    public void dump(java.io.PrintWriter p0, java.lang.String p1) {}
    public java.util.List getAllowedPackages() { return (meglerProps.get("AllowedPackages") != null ? (java.util.List) meglerProps.get("AllowedPackages") : new java.util.ArrayList()); }
    public java.util.List getDeduplicationPackageOrder() { return (meglerProps.get("DeduplicationPackageOrder") != null ? (java.util.List) meglerProps.get("DeduplicationPackageOrder") : new java.util.ArrayList()); }
    public android.os.Bundle getExtras() { return (android.os.Bundle) meglerProps.get("Extras"); }
    public java.util.List getPreferredFeatures() { return (meglerProps.get("PreferredFeatures") != null ? (java.util.List) meglerProps.get("PreferredFeatures") : new java.util.ArrayList()); }
    public boolean shouldPerformActiveScan() { return Boolean.TRUE.equals(meglerProps.get("ShouldPerformActiveScan")); }
    public boolean shouldRemoveDuplicates() { return !getDeduplicationPackageOrder().isEmpty(); }
    public void writeToParcel(android.os.Parcel p0, int p1) { megler.Parcels.write(p0, this); }
    protected RouteDiscoveryPreference() {}
    @Override public boolean equals(Object o) { return o instanceof RouteDiscoveryPreference && meglerProps.equals(((RouteDiscoveryPreference) o).meglerProps); }
    @Override public int hashCode() { return meglerProps.hashCode(); }
    @Override public String toString() { return "RouteDiscoveryRequest{ preferredFeatures=" + getPreferredFeatures() + ", activeScan=" + shouldPerformActiveScan() + " }"; }
    public static final class Builder {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public Builder(android.media.RouteDiscoveryPreference p0) { meglerProps.putAll(p0.meglerProps); }
        public Builder(java.util.Collection p0) {
            this(new java.util.ArrayList(), false);
            java.util.LinkedHashSet<Object> all = new java.util.LinkedHashSet<>();
            for (Object o : p0) {
                all.addAll(((RouteDiscoveryPreference) o).getPreferredFeatures());
                if (((RouteDiscoveryPreference) o).shouldPerformActiveScan()) meglerProps.put("ShouldPerformActiveScan", Boolean.TRUE);
            }
            meglerProps.put("PreferredFeatures", new java.util.ArrayList<>(all));
        }
        public Builder(java.util.List p0, boolean p1) { meglerProps.put("PreferredFeatures", new java.util.ArrayList<>(p0)); meglerProps.put("ShouldPerformActiveScan", Boolean.valueOf(p1)); }
        public android.media.RouteDiscoveryPreference build() { android.media.RouteDiscoveryPreference x = new android.media.RouteDiscoveryPreference(); x.meglerProps.putAll(meglerProps); return x; }
        public android.media.RouteDiscoveryPreference.Builder setAllowedPackages(java.util.List p0) { meglerProps.put("AllowedPackages", p0); return this; }
        public android.media.RouteDiscoveryPreference.Builder setDeduplicationPackageOrder(java.util.List p0) { meglerProps.put("DeduplicationPackageOrder", p0); return this; }
        public android.media.RouteDiscoveryPreference.Builder setExtras(android.os.Bundle p0) { meglerProps.put("Extras", p0); return this; }
        public android.media.RouteDiscoveryPreference.Builder setPreferredFeatures(java.util.List p0) { meglerProps.put("PreferredFeatures", p0); return this; }
        public android.media.RouteDiscoveryPreference.Builder setShouldPerformActiveScan(boolean p0) { meglerProps.put("ShouldPerformActiveScan", Boolean.valueOf(p0)); return this; }
    }
}
