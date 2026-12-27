package android.util;

import java.util.Arrays;
import java.util.Collection;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;

/**
 * A map kept in two arrays, its keys in the order of their hash codes, as Android's: asked by place (keyAt, valueAt) as quickly as by key. (It was a LinkedHashMap, whose
 * entries were all copied for each place asked for: a loop over a map of a hundred made ten thousand of them.)
 */
public final class ArrayMap<K, V> implements Map<K, V> {
    private static final int[] NO_HASHES = new int[0];
    private static final Object[] NOTHING = new Object[0];
    public static final ArrayMap EMPTY = new ArrayMap<>(-1);
    private int[] mHashes = NO_HASHES;
    private Object[] mArray = NOTHING; // key, value, key, value
    private int mSize;
    private final boolean mIdentity, mFixed;

    public ArrayMap() { this(0, false); }
    public ArrayMap(int cap) { this(cap, false); }
    public ArrayMap(int cap, boolean identityHashCode) {
        mIdentity = identityHashCode;
        mFixed = cap < 0;
        if (cap > 0) { mHashes = new int[cap]; mArray = new Object[cap << 1]; }
    }
    public ArrayMap(ArrayMap<K, V> m) { this(); if (m != null) putAll(m); }
    public ArrayMap(Map<K, V> m) { this(); if (m != null) putAll(m); }

    private int hash(Object key) { return key == null ? 0 : mIdentity ? System.identityHashCode(key) : key.hashCode(); }
    /* Where the key is; or the complement of where it would go. */
    private int find(Object key) {
        final int h = hash(key), n = mSize;
        final int at = Arrays.binarySearch(mHashes, 0, n, h);
        if (at < 0) return at;
        int end = at;
        for (; end < n && mHashes[end] == h; end++) if (key == null ? mArray[end << 1] == null : key.equals(mArray[end << 1])) return end;
        for (int i = at - 1; i >= 0 && mHashes[i] == h; i--) if (key == null ? mArray[i << 1] == null : key.equals(mArray[i << 1])) return i;
        return ~end;
    }
    private void check(int i) { if (i < 0 || i >= mSize) throw new ArrayIndexOutOfBoundsException(i); }
    private void room(int n) {
        if (mFixed) throw new UnsupportedOperationException("ArrayMap is immutable");
        if (n <= mHashes.length) return;
        final int cap = Math.max(n, mSize < 4 ? 4 : mSize < 8 ? 8 : mSize + (mSize >> 1));
        mHashes = Arrays.copyOf(mHashes, cap);
        mArray = Arrays.copyOf(mArray, cap << 1);
    }
    public int indexOfKey(Object key) { return find(key); }
    public int indexOfValue(Object value) { for (int i = 0; i < mSize; i++) if (value == null ? mArray[(i << 1) + 1] == null : value.equals(mArray[(i << 1) + 1])) return i; return -1; }
    @SuppressWarnings("unchecked") public K keyAt(int i) { check(i); return (K) mArray[i << 1]; }
    @SuppressWarnings("unchecked") public V valueAt(int i) { check(i); return (V) mArray[(i << 1) + 1]; }
    public V setValueAt(int i, V v) { final V was = valueAt(i); mArray[(i << 1) + 1] = v; return was; }
    public V removeAt(int i) {
        final V was = valueAt(i);
        final int n = --mSize;
        System.arraycopy(mHashes, i + 1, mHashes, i, n - i);
        System.arraycopy(mArray, (i + 1) << 1, mArray, i << 1, (n - i) << 1);
        mArray[n << 1] = mArray[(n << 1) + 1] = null;
        return was;
    }
    public void ensureCapacity(int c) { if (c > mHashes.length) room(c); }
    public void erase() { Arrays.fill(mArray, 0, mSize << 1, null); mSize = 0; }
    public void validate() {}
    public void append(K key, V value) { put(key, value); }

    @Override public int size() { return mSize; }
    @Override public boolean isEmpty() { return mSize <= 0; }
    @Override public void clear() { if (mSize > 0) { mHashes = NO_HASHES; mArray = NOTHING; mSize = 0; } }
    @Override public boolean containsKey(Object key) { return find(key) >= 0; }
    @Override public boolean containsValue(Object value) { return indexOfValue(value) >= 0; }
    @SuppressWarnings("unchecked") @Override public V get(Object key) { final int i = find(key); return i >= 0 ? (V) mArray[(i << 1) + 1] : null; }
    @Override public V put(K key, V value) {
        int i = find(key);
        if (i >= 0) return setValueAt(i, value);
        i = ~i;
        room(mSize + 1);
        System.arraycopy(mHashes, i, mHashes, i + 1, mSize - i);
        System.arraycopy(mArray, i << 1, mArray, (i + 1) << 1, (mSize - i) << 1);
        mHashes[i] = hash(key);
        mArray[i << 1] = key;
        mArray[(i << 1) + 1] = value;
        mSize++;
        return null;
    }
    @Override public V remove(Object key) { final int i = find(key); return i >= 0 ? removeAt(i) : null; }
    @Override public void putAll(Map<? extends K, ? extends V> m) { ensureCapacity(mSize + m.size()); for (Entry<? extends K, ? extends V> e : m.entrySet()) put(e.getKey(), e.getValue()); }
    public void putAll(ArrayMap<? extends K, ? extends V> m) { ensureCapacity(mSize + m.mSize); for (int i = 0; i < m.mSize; i++) put(m.keyAt(i), m.valueAt(i)); }
    public boolean containsAll(Collection<?> c) { for (Object o : c) if (!containsKey(o)) return false; return true; }
    public boolean removeAll(Collection<?> c) { final int n = mSize; for (Object o : c) remove(o); return n != mSize; }
    public boolean retainAll(Collection<?> c) { final int n = mSize; for (int i = n - 1; i >= 0; i--) if (!c.contains(keyAt(i))) removeAt(i); return n != mSize; }
    @Override public Set<Entry<K, V>> entrySet() {
        return new java.util.AbstractSet<Entry<K, V>>() {
            @Override public int size() { return mSize; }
            @Override public void clear() { ArrayMap.this.clear(); }
            @Override public boolean contains(Object o) { if (!(o instanceof Entry)) return false; final int i = find(((Entry<?, ?>) o).getKey()); return i >= 0 && java.util.Objects.equals(valueAt(i), ((Entry<?, ?>) o).getValue()); }
            @Override public Iterator<Entry<K, V>> iterator() { return new Walk<Entry<K, V>>() { @Override Entry<K, V> at(int i) { return new Pair(i); } }; }
        };
    }
    @Override public Set<K> keySet() {
        return new java.util.AbstractSet<K>() {
            @Override public int size() { return mSize; }
            @Override public void clear() { ArrayMap.this.clear(); }
            @Override public boolean contains(Object o) { return containsKey(o); }
            @Override public boolean remove(Object o) { final int i = find(o); if (i < 0) return false; removeAt(i); return true; }
            @Override public Iterator<K> iterator() { return new Walk<K>() { @Override K at(int i) { return keyAt(i); } }; }
        };
    }
    @Override public Collection<V> values() {
        return new java.util.AbstractCollection<V>() {
            @Override public int size() { return mSize; }
            @Override public void clear() { ArrayMap.this.clear(); }
            @Override public Iterator<V> iterator() { return new Walk<V>() { @Override V at(int i) { return valueAt(i); } }; }
        };
    }
    private abstract class Walk<T> implements Iterator<T> {
        private int mAt, mEnd = mSize;
        private boolean mGiven;
        abstract T at(int i);
        @Override public boolean hasNext() { return mAt < mEnd; }
        @Override public T next() { if (!hasNext()) throw new NoSuchElementException(); mGiven = true; return at(mAt++); }
        @Override public void remove() { if (!mGiven) throw new IllegalStateException(); removeAt(--mAt); mEnd--; mGiven = false; }
    }
    private final class Pair implements Entry<K, V> {
        private final int mAt;
        private final K mKey;
        Pair(int at) { mAt = at; mKey = keyAt(at); }
        private int now() { return mAt < mSize && mArray[mAt << 1] == mKey ? mAt : find(mKey); }
        @Override public K getKey() { return mKey; }
        @Override public V getValue() { final int i = now(); return i >= 0 ? valueAt(i) : null; }
        @Override public V setValue(V v) { final int i = now(); if (i < 0) throw new ConcurrentModificationException(); return setValueAt(i, v); }
        @Override public boolean equals(Object o) { return o instanceof Entry && java.util.Objects.equals(mKey, ((Entry<?, ?>) o).getKey()) && java.util.Objects.equals(getValue(), ((Entry<?, ?>) o).getValue()); }
        @Override public int hashCode() { return java.util.Objects.hashCode(mKey) ^ java.util.Objects.hashCode(getValue()); }
        @Override public String toString() { return mKey + "=" + getValue(); }
    }
    @Override public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Map) || ((Map<?, ?>) o).size() != mSize) return false;
        final Map<?, ?> m = (Map<?, ?>) o;
        try {
            for (int i = 0; i < mSize; i++) {
                final Object key = keyAt(i), mine = valueAt(i), other = m.get(key);
                if (mine == null ? other != null || !m.containsKey(key) : !mine.equals(other)) return false;
            }
        } catch (NullPointerException | ClassCastException e) {
            return false;
        }
        return true;
    }
    @Override public int hashCode() { int h = 0; for (int i = 0; i < mSize; i++) h += mHashes[i] ^ java.util.Objects.hashCode(mArray[(i << 1) + 1]); return h; }
    @Override public String toString() {
        final StringBuilder b = new StringBuilder("{");
        for (int i = 0; i < mSize; i++) {
            if (i > 0) b.append(", ");
            final Object key = keyAt(i), value = valueAt(i);
            b.append(key != this ? key : "(this Map)").append('=').append(value != this ? value : "(this Map)");
        }
        return b.append('}').toString();
    }
}
