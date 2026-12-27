package android.util;

import java.util.Collection;
import java.util.Iterator;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** A set kept in an array in the order of its hash codes, as Android's: asked by place as quickly as by value (ArrayMap's keys). */
public final class ArraySet<E> implements Collection<E>, Set<E> {
    private final ArrayMap<E, Boolean> mAll;
    public ArraySet() { this(0, false); }
    public ArraySet(int cap) { this(cap, false); }
    public ArraySet(int cap, boolean identityHashCode) { mAll = new ArrayMap<>(Math.max(cap, 0), identityHashCode); }
    public ArraySet(ArraySet<E> s) { this(); if (s != null) addAll(s); }
    public ArraySet(Collection<? extends E> s) { this(); if (s != null) addAll(s); }
    public ArraySet(E[] a) { this(); if (a != null) for (E e : a) add(e); }
    public int indexOf(Object key) { return mAll.indexOfKey(key); }
    public E valueAt(int i) { return mAll.keyAt(i); }
    public E valueAtUnchecked(int i) { return mAll.keyAt(i); }
    public E removeAt(int i) { final E e = mAll.keyAt(i); mAll.removeAt(i); return e; }
    public void ensureCapacity(int c) { mAll.ensureCapacity(c); }
    public void append(E e) { add(e); }
    public void addAll(ArraySet<? extends E> s) { ensureCapacity(size() + s.size()); for (int i = 0; i < s.size(); i++) add(s.valueAt(i)); }
    public boolean removeAll(ArraySet<? extends E> s) { final int n = size(); for (int i = 0; i < s.size(); i++) remove(s.valueAt(i)); return n != size(); }
    @Override public int size() { return mAll.size(); }
    @Override public boolean isEmpty() { return mAll.isEmpty(); }
    @Override public void clear() { mAll.clear(); }
    @Override public boolean contains(Object o) { return mAll.containsKey(o); }
    @Override public boolean add(E e) { if (mAll.indexOfKey(e) >= 0) return false; mAll.put(e, Boolean.TRUE); return true; }
    @Override public boolean remove(Object o) { final int i = mAll.indexOfKey(o); if (i < 0) return false; mAll.removeAt(i); return true; }
    @Override public boolean addAll(Collection<? extends E> c) { ensureCapacity(size() + c.size()); boolean added = false; for (E e : c) added |= add(e); return added; }
    @Override public boolean containsAll(Collection<?> c) { return mAll.containsAll(c); }
    @Override public boolean removeAll(Collection<?> c) { return mAll.removeAll(c); }
    @Override public boolean retainAll(Collection<?> c) { return mAll.retainAll(c); }
    @Override public boolean removeIf(Predicate<? super E> which) { boolean any = false; for (int i = size() - 1; i >= 0; i--) if (which.test(valueAt(i))) { removeAt(i); any = true; } return any; }
    @Override public void forEach(Consumer<? super E> to) { for (int i = 0; i < size(); i++) to.accept(valueAt(i)); }
    @Override public Iterator<E> iterator() { return mAll.keySet().iterator(); }
    @Override public Object[] toArray() { return mAll.keySet().toArray(); }
    @Override public <T> T[] toArray(T[] a) { return mAll.keySet().toArray(a); }
    @Override public boolean equals(Object o) { return this == o || o instanceof Set && ((Set<?>) o).size() == size() && ((Set<?>) o).containsAll(this); }
    @Override public int hashCode() { int h = 0; for (int i = 0; i < size(); i++) h += java.util.Objects.hashCode(valueAt(i)); return h; }
    @Override public String toString() {
        final StringBuilder b = new StringBuilder("{");
        for (int i = 0; i < size(); i++) { final Object e = valueAt(i); b.append(i > 0 ? ", " : "").append(e != this ? e : "(this Set)"); }
        return b.append('}').toString();
    }
}
