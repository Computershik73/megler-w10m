package android.animation;

/* A converter that can go back too: an animation given only where to go reads where it starts from its property, and turns
 * that back into what it animates. (Written by hand: a generated one's invert() was itself, which converted the wrong way.) */
public abstract class BidirectionalTypeConverter<T, V> extends TypeConverter<T, V> {
    private BidirectionalTypeConverter<V, T> mInverted;
    public BidirectionalTypeConverter(Class<T> from, Class<V> to) { super(from, to); }
    public abstract T convertBack(V value);
    public BidirectionalTypeConverter<V, T> invert() {
        if (mInverted == null) {
            final BidirectionalTypeConverter<T, V> me = this;
            mInverted = new BidirectionalTypeConverter<V, T>(getTargetType(), getSourceType()) {
                @Override public T convert(V value) { return me.convertBack(value); }
                @Override public V convertBack(T value) { return me.convert(value); }
                @Override public BidirectionalTypeConverter<T, V> invert() { return me; }
            };
        }
        return mInverted;
    }
}
