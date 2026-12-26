package java.util.stream;

import java.util.Comparator;
import java.util.Spliterator;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Megler: what takeWhile and dropWhile of the streams go over (Stream.java.members and the three primitive ones'): the elements before
 * the first one the predicate refuses, or those from it on, one after another -- they are never split, which a parallel stream allows.
 */
final class WhileSpliterators<T> implements Spliterator<T>, Consumer<T> {
    private final Spliterator<T> from;
    private final Predicate<? super T> holds;
    private final boolean taking;
    private boolean ended, begun;
    private T now;

    WhileSpliterators(Spliterator<T> from, Predicate<? super T> holds, boolean taking) {
        this.from = from;
        this.holds = java.util.Objects.requireNonNull(holds);
        this.taking = taking;
    }

    @Override
    public void accept(T t) {
        now = t;
    }

    @Override
    public boolean tryAdvance(Consumer<? super T> action) {
        while (!ended && from.tryAdvance(this)) {
            T t = now;
            now = null;
            if (taking) {
                if (!holds.test(t)) {
                    break;
                }
            } else if (!begun) {
                if (holds.test(t)) {
                    continue;
                }
                begun = true;
            }
            action.accept(t);
            return true;
        }
        ended = true;
        return false;
    }

    @Override
    public Spliterator<T> trySplit() {
        return null;
    }

    @Override
    public long estimateSize() {
        return from.estimateSize();
    }

    @Override
    public int characteristics() {
        return from.characteristics() & ~(SIZED | SUBSIZED);
    }

    @Override
    public Comparator<? super T> getComparator() {
        return from.getComparator();
    }
}
