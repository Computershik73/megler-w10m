package megler.test.data;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.Writer;
import java.lang.reflect.Method;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.Period;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Collector;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * What Java 9 to 17 added to java.* and Android has from Android 10 to 14 (API 29 to 34), the level apps are told: Megler's libcore is
 * Android 9's, and what it lacked is the overlay's (core/libcore-overlay). Alipay ended on AtomicReference.compareAndExchange (report
 * #350). By reflection, the SDK this app is built with not having them; each answers what does not hold, nothing when all does.
 */
final class NewerJava {
    private NewerJava() {}

    /** A public method called by its name and its parameters' types, of the class that declares it: `on` null for a static one. */
    private static Object call(Class<?> c, Object on, String name, Object... typesAndValues) throws Exception {
        int n = typesAndValues.length / 2;
        Class<?>[] types = new Class<?>[n];
        Object[] values = new Object[n];
        for (int i = 0; i < n; i++) { types[i] = (Class<?>) typesAndValues[2 * i]; values[i] = typesAndValues[2 * i + 1]; }
        Method m = c.getMethod(name, types);
        try { return m.invoke(on, values); }
        catch (java.lang.reflect.InvocationTargetException e) { throw e.getCause() instanceof Exception ? (Exception) e.getCause() : e; }
    }
    private static final class Said {
        final StringBuilder wrong = new StringBuilder();
        void is(String what, Object want, Object got) { if (!String.valueOf(want).equals(String.valueOf(got))) wrong.append(what).append(": ").append(got).append(" not ").append(want).append("; "); }
        interface Try { Object get() throws Exception; }
        void is(String what, Object want, Try t) { Object got; try { got = t.get(); } catch (Throwable e) { got = e.getClass().getSimpleName(); } is(what, want, got); }
    }

    static String atomics() {
        Said s = new Said();
        Object[][] all = {
            { new java.util.concurrent.atomic.AtomicBoolean(true), boolean.class, true, false }, { new java.util.concurrent.atomic.AtomicInteger(5), int.class, 5, 6 },
            { new java.util.concurrent.atomic.AtomicLong(5L), long.class, 5L, 6L }, { new java.util.concurrent.atomic.AtomicReference<>("five"), Object.class, "five", "six" } };
        for (final Object[] a : all) {
            final Class<?> c = a[0].getClass(), t = (Class<?>) a[1];
            String n = c.getSimpleName();
            s.is(n + " exchanged", a[2], () -> call(c, a[0], "compareAndExchange", t, a[2], t, a[3]));
            s.is(n + " refused", a[3], () -> call(c, a[0], "compareAndExchangeAcquire", t, a[2], t, a[2]));
            s.is(n + " acquired", a[3], () -> call(c, a[0], "getAcquire"));
            s.is(n + " weakly", true, () -> call(c, a[0], "weakCompareAndSetRelease", t, a[3], t, a[2]));
            s.is(n + " released", a[3], () -> { call(c, a[0], "setRelease", t, a[3]); return call(c, a[0], "getPlain"); });
        }
        Object[][] arrays = {
            { new java.util.concurrent.atomic.AtomicIntegerArray(new int[] { 1, 5 }), int.class, 5, 6 }, { new java.util.concurrent.atomic.AtomicLongArray(new long[] { 1, 5 }), long.class, 5L, 6L },
            { new java.util.concurrent.atomic.AtomicReferenceArray<>(new String[] { "one", "five" }), Object.class, "five", "six" } };
        for (final Object[] a : arrays) {
            final Class<?> c = a[0].getClass(), t = (Class<?>) a[1];
            s.is(c.getSimpleName(), a[2] + " " + a[3] + " " + a[3], () -> call(c, a[0], "compareAndExchange", int.class, 1, t, a[2], t, a[3]) + " "
                + call(c, a[0], "compareAndExchange", int.class, 1, t, a[2], t, a[2]) + " " + call(c, a[0], "getOpaque", int.class, 1));
        }
        return s.wrong.toString();
    }

    static String streamsOfBytes(File dir) {
        Said s = new Said();
        InputStream in = new ByteArrayInputStream("0123456789".getBytes(StandardCharsets.UTF_8));
        s.is("readNBytes", "0123", () -> new String((byte[]) call(InputStream.class, in, "readNBytes", int.class, 4), "UTF-8"));
        s.is("skipNBytes", "6", () -> { call(InputStream.class, in, "skipNBytes", long.class, 2L); return String.valueOf((char) in.read()); });
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        s.is("transferTo", "3 789", () -> call(InputStream.class, in, "transferTo", OutputStream.class, out) + " " + call(ByteArrayOutputStream.class, out, "toString", Charset.class, StandardCharsets.UTF_8));
        s.is("skipNBytes past the end", "EOFException", () -> call(InputStream.class, in, "skipNBytes", long.class, 1L));
        byte[] many = new byte[50000];
        Arrays.fill(many, (byte) 7);
        s.is("readAllBytes", true, () -> Arrays.equals(many, (byte[]) call(InputStream.class, new ByteArrayInputStream(many), "readAllBytes")));
        s.is("nullInputStream", "-1 IOException", () -> {
            InputStream none = (InputStream) call(InputStream.class, null, "nullInputStream");
            int r = none.read();
            none.close();
            try { none.read(); return "read"; } catch (java.io.IOException e) { return r + " IOException"; }
        });
        s.is("nullOutputStream", "ok", () -> { ((OutputStream) call(OutputStream.class, null, "nullOutputStream")).write(many); return "ok"; });
        StringWriter written = new StringWriter();
        s.is("Reader.transferTo", "5 words", () -> call(Reader.class, new StringReader("words"), "transferTo", Writer.class, written) + " " + written);
        s.is("nullReader, nullWriter", -1, () -> { ((Writer) call(Writer.class, null, "nullWriter")).write("gone"); return ((Reader) call(Reader.class, null, "nullReader")).read(); });
        final File file = new File(dir, "newer-java.txt"), other = new File(dir, "newer-java-2.txt");
        s.is("FileWriter and FileReader of a charset", "24 \u0441\u043b\u043e\u0432\u043e \u0438 \u0434\u0435\u043b\u043e", () -> {
            try (Writer w = java.io.FileWriter.class.getConstructor(File.class, Charset.class).newInstance(file, StandardCharsets.UTF_16LE)) { w.write("\u0441\u043b\u043e\u0432\u043e \u0438 \u0434\u0435\u043b\u043e"); }
            long size = file.length();
            char[] c = new char[40];
            try (Reader r = java.io.FileReader.class.getConstructor(File.class, Charset.class).newInstance(file, StandardCharsets.UTF_16LE)) { return size + " " + new String(c, 0, r.read(c)); }
        });
        s.is("PrintStream of a charset", 4, () -> {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            java.io.PrintStream p = java.io.PrintStream.class.getConstructor(OutputStream.class, boolean.class, Charset.class).newInstance(b, true, StandardCharsets.UTF_16LE);
            p.print("ab");
            p.flush();
            return b.size();
        });
        s.is("Files", "\u0434\u0430 -1 2", () -> {
            Class<?> f = java.nio.file.Files.class;
            Path one = (Path) call(Path.class, null, "of", String.class, file.getPath(), String[].class, new String[0]), two = other.toPath();
            java.nio.file.OpenOption[] none = new java.nio.file.OpenOption[0];
            call(f, null, "writeString", Path.class, one, CharSequence.class, "\u0434\u0430", java.nio.file.OpenOption[].class, none);
            call(f, null, "writeString", Path.class, two, CharSequence.class, "\u0434\u0430", java.nio.file.OpenOption[].class, none);
            Object same = call(f, null, "mismatch", Path.class, one, Path.class, two), read = call(f, null, "readString", Path.class, one);
            call(f, null, "writeString", Path.class, two, CharSequence.class, "\u0434\u043e", java.nio.file.OpenOption[].class, none);
            return read + " " + same + " " + ((Long) call(f, null, "mismatch", Path.class, one, Path.class, two) - 1);
        });
        /* (Android gives an app no file store of its files: Files.getFileStore refuses. An own one that says no block size has none.) */
        s.is("Files.getFileStore", "SecurityException", () -> java.nio.file.Files.getFileStore(dir.toPath()));
        s.is("FileStore.getBlockSize", "UnsupportedOperationException", () -> call(java.nio.file.FileStore.class, new Store(), "getBlockSize"));
        file.delete();
        other.delete();
        return s.wrong.toString();
    }

    private static final class Store extends java.nio.file.FileStore {
        @Override public String name() { return "store"; }
        @Override public String type() { return "none"; }
        @Override public boolean isReadOnly() { return true; }
        @Override public long getTotalSpace() { return 0; }
        @Override public long getUsableSpace() { return 0; }
        @Override public long getUnallocatedSpace() { return 0; }
        @Override public boolean supportsFileAttributeView(Class<? extends java.nio.file.attribute.FileAttributeView> type) { return false; }
        @Override public boolean supportsFileAttributeView(String name) { return false; }
        @Override public <V extends java.nio.file.attribute.FileStoreAttributeView> V getFileStoreAttributeView(Class<V> type) { return null; }
        @Override public Object getAttribute(String attribute) { return null; }
    }

    static String time() {
        Said s = new Said();
        final Duration d = Duration.ofSeconds(93784, 5000000);
        s.is("Duration's parts", "1 2 3 4 5 5000000 93784", () -> {
            StringBuilder b = new StringBuilder();
            for (String m : new String[] { "toDaysPart", "toHoursPart", "toMinutesPart", "toSecondsPart", "toMillisPart", "toNanosPart", "toSeconds" }) b.append(b.length() > 0 ? " " : "").append(call(Duration.class, d, m));
            return b;
        });
        s.is("Duration.dividedBy", 26, () -> call(Duration.class, d, "dividedBy", Duration.class, Duration.ofHours(1)));
        s.is("Duration.truncatedTo", "PT26H3M", () -> call(Duration.class, d, "truncatedTo", java.time.temporal.TemporalUnit.class, ChronoUnit.MINUTES));
        s.is("Duration multiplied and divided", "PT52H6M8.01S PT13H1M32.0025S", () -> d.multipliedBy(2) + " " + d.dividedBy(2));
        s.is("datesUntil", 3, () -> ((Stream<?>) call(LocalDate.class, LocalDate.of(2024, 1, 30), "datesUntil", LocalDate.class, LocalDate.of(2024, 2, 2))).count());
        s.is("datesUntil by months", "[2024-01-31, 2024-02-29, 2024-03-31, 2024-04-30]", () -> ((Stream<?>) call(LocalDate.class, LocalDate.of(2024, 1, 31), "datesUntil",
            LocalDate.class, LocalDate.of(2024, 5, 1), Period.class, Period.ofMonths(1))).collect(Collectors.toList()));
        s.is("ofInstant", "2024-02-29 12:30", () -> call(LocalDate.class, null, "ofInstant", Instant.class, Instant.parse("2024-02-29T12:30:00Z"), ZoneId.class, ZoneOffset.UTC) + " "
            + call(LocalTime.class, null, "ofInstant", Instant.class, Instant.parse("2024-02-29T12:30:00Z"), ZoneId.class, ZoneOffset.UTC));
        s.is("toEpochSecond", 1709209800, () -> call(LocalDate.class, LocalDate.of(2024, 2, 29), "toEpochSecond", LocalTime.class, LocalTime.of(12, 30), ZoneOffset.class, ZoneOffset.UTC));
        s.is("TimeUnit", "HOURS HOURS 93784005 -1", () -> call(TimeUnit.class, null, "of", ChronoUnit.class, ChronoUnit.HOURS) + " " + ((ChronoUnit) call(TimeUnit.class, TimeUnit.HOURS, "toChronoUnit")).name() + " "
            + call(TimeUnit.class, TimeUnit.MILLISECONDS, "convert", Duration.class, d) + " " + call(TimeUnit.class, TimeUnit.SECONDS, "convert", Duration.class, Duration.ofMillis(-1500)));
        return s.wrong.toString();
    }

    @SuppressWarnings("unchecked")
    static String streams() {
        Said s = new Said();
        final Predicate<Integer> small = x -> x < 4;
        s.is("takeWhile", "[1, 2, 3]", () -> ((Stream<Integer>) call(Stream.class, Stream.of(1, 2, 3, 4, 1), "takeWhile", Predicate.class, small)).collect(Collectors.toList()));
        s.is("dropWhile", "[4, 1]", () -> ((Stream<Integer>) call(Stream.class, Stream.of(1, 2, 3, 4, 1), "dropWhile", Predicate.class, small)).collect(Collectors.toList()));
        s.is("takeWhile in parallel", 1000, () -> ((Stream<Integer>) call(Stream.class, IntStream.range(0, 5000).boxed().parallel(), "takeWhile", Predicate.class, (Predicate<Integer>) x -> x < 1000)).count());
        s.is("iterate", "[1, 2, 4, 8]", () -> ((Stream<Integer>) call(Stream.class, null, "iterate", Object.class, 1, Predicate.class, (Predicate<Integer>) x -> x < 10,
            UnaryOperator.class, (UnaryOperator<Integer>) x -> x * 2)).collect(Collectors.toList()));
        s.is("ofNullable", "0 1", () -> ((Stream<?>) call(Stream.class, null, "ofNullable", Object.class, null)).count() + " " + ((Stream<?>) call(Stream.class, null, "ofNullable", Object.class, "a")).count());
        s.is("mapMulti", "[1, 1, 2, 2]", () -> ((Stream<Integer>) call(Stream.class, Stream.of(1, 2), "mapMulti", java.util.function.BiConsumer.class,
            (java.util.function.BiConsumer<Integer, Consumer<Integer>>) (x, c) -> { c.accept(x); c.accept(x); })).collect(Collectors.toList()));
        s.is("IntStream", "3 7", () -> ((IntStream) call(IntStream.class, IntStream.range(0, 10), "takeWhile", IntPredicate.class, (IntPredicate) x -> x < 3)).count() + " "
            + ((IntStream) call(IntStream.class, IntStream.range(0, 10), "dropWhile", IntPredicate.class, (IntPredicate) x -> x < 3)).count());
        s.is("teeing", "3 of 6", () -> Stream.of(1, 2, 3).collect((Collector<Integer, ?, String>) call(Collectors.class, null, "teeing", Collector.class, Collectors.counting(), Collector.class,
            Collectors.summingInt((Integer x) -> x), java.util.function.BiFunction.class, (java.util.function.BiFunction<Long, Integer, String>) (a, b) -> a + " of " + b)));
        s.is("filtering, flatMapping", "[1, 2, 3] [1, 1, 4, 4]", () -> Stream.of(1, 2, 3, 4).collect((Collector<Integer, ?, List<Integer>>) call(Collectors.class, null, "filtering", Predicate.class, small, Collector.class, Collectors.toList()))
            + " " + Stream.of(1, 4).collect((Collector<Integer, ?, List<Integer>>) call(Collectors.class, null, "flatMapping", Function.class, (Function<Integer, Stream<Integer>>) x -> Stream.of(x, x), Collector.class, Collectors.toList())));
        s.is("Collection.toArray", "String[] 2", () -> {
            Object[] a = (Object[]) call(java.util.Collection.class, new ArrayList<>(Arrays.asList("a", "b")), "toArray", IntFunction.class, (IntFunction<String[]>) String[]::new);
            return a.getClass().getSimpleName() + " " + a.length;
        });
        return s.wrong.toString();
    }

    @SuppressWarnings("unchecked")
    static String others() {
        Said s = new Said();
        s.is("OptionalInt", "true 7 1", () -> call(java.util.OptionalInt.class, java.util.OptionalInt.empty(), "isEmpty") + " " + call(java.util.OptionalInt.class, java.util.OptionalInt.of(7), "orElseThrow") + " "
            + ((IntStream) call(java.util.OptionalInt.class, java.util.OptionalInt.of(7), "stream")).count());
        s.is("OptionalDouble", "NoSuchElementException", () -> call(java.util.OptionalDouble.class, java.util.OptionalDouble.empty(), "orElseThrow"));
        s.is("Predicate.not", "[4]", () -> Stream.of(1, 4).filter((Predicate<Integer>) call(Predicate.class, null, "not", Predicate.class, (Predicate<Integer>) x -> x < 4)).collect(Collectors.toList()));
        final java.util.regex.Pattern p = java.util.regex.Pattern.compile("[0-9]+");
        s.is("Matcher.replaceAll", "a<1>b<22>", () -> call(java.util.regex.Matcher.class, p.matcher("a1b22"), "replaceAll", Function.class, (Function<java.util.regex.MatchResult, String>) m -> "<" + m.group() + ">"));
        s.is("Matcher.results", 2, () -> ((Stream<?>) call(java.util.regex.Matcher.class, p.matcher("a1b22"), "results")).count());
        s.is("Matcher to a StringBuilder", "ax-b", () -> {
            java.util.regex.Matcher m = p.matcher("a1-b");
            StringBuilder b = new StringBuilder();
            m.find();
            call(java.util.regex.Matcher.class, m, "appendReplacement", StringBuilder.class, b, String.class, "x");
            return call(java.util.regex.Matcher.class, m, "appendTail", StringBuilder.class, b);
        });
        s.is("asMatchPredicate", "true false", () -> { Predicate<String> all = (Predicate<String>) call(java.util.regex.Pattern.class, p, "asMatchPredicate"); return all.test("12") + " " + all.test("a12"); });
        s.is("URLEncoder, URLDecoder", "%D0%B4%D0%B0+1 \u0434\u0430 1", () -> {
            Object e = call(java.net.URLEncoder.class, null, "encode", String.class, "\u0434\u0430 1", Charset.class, StandardCharsets.UTF_8);
            return e + " " + call(java.net.URLDecoder.class, null, "decode", String.class, e, Charset.class, StandardCharsets.UTF_8);
        });
        s.is("Enumeration.asIterator", "a", () -> ((java.util.Iterator<?>) call(java.util.Enumeration.class, java.util.Collections.enumeration(Arrays.asList("a")), "asIterator")).next());
        s.is("Properties.storeToXML", true, () -> {
            java.util.Properties one = new java.util.Properties(), two = new java.util.Properties();
            one.setProperty("k", "\u0434\u0430");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            call(java.util.Properties.class, one, "storeToXML", OutputStream.class, out, String.class, "said", Charset.class, StandardCharsets.UTF_8);
            two.loadFromXML(new ByteArrayInputStream(out.toByteArray()));
            return one.equals(two);
        });
        s.is("Objects.checkIndex", "3 IndexOutOfBoundsException", () -> {
            Object at = call(java.util.Objects.class, null, "checkIndex", long.class, 3L, long.class, 4L);
            try { call(java.util.Objects.class, null, "checkIndex", long.class, 4L, long.class, 4L); return at; } catch (IndexOutOfBoundsException e) { return at + " IndexOutOfBoundsException"; }
        });
        s.is("exceptionallyCompose", "mended", () -> {
            CompletableFuture<String> f = new CompletableFuture<>();
            f.completeExceptionally(new IllegalStateException("broken"));
            return ((CompletableFuture<?>) call(CompletableFuture.class, f, "exceptionallyCompose", Function.class, (Function<Throwable, CompletableFuture<String>>) e -> CompletableFuture.completedFuture("mended"))).get(5, TimeUnit.SECONDS);
        });
        s.is("setCurrentBlocker", "me", () -> {
            call(java.util.concurrent.locks.LockSupport.class, null, "setCurrentBlocker", Object.class, "me");
            Object b = java.util.concurrent.locks.LockSupport.getBlocker(Thread.currentThread());
            call(java.util.concurrent.locks.LockSupport.class, null, "setCurrentBlocker", Object.class, null);
            return b;
        });
        s.is("trySetAccessible", true, () -> call(java.lang.reflect.AccessibleObject.class, NewerJava.class.getDeclaredMethod("others"), "trySetAccessible"));
        s.is("onSpinWait", null, () -> call(Thread.class, null, "onSpinWait"));
        s.is("Flow", "true 256", () -> Class.forName("java.util.concurrent.Flow$Processor").isInterface() + " " + call(Class.forName("java.util.concurrent.Flow"), null, "defaultBufferSize"));
        s.is("SSLEngine.getApplicationProtocol", true, () -> {
            Object said = call(javax.net.ssl.SSLEngine.class, javax.net.ssl.SSLContext.getDefault().createSSLEngine(), "getApplicationProtocol");
            return said == null || "".equals(said);
        });
        s.is("InMemoryDexClassLoader with libraries' folders", 3, () -> Class.forName("dalvik.system.InMemoryDexClassLoader").getConstructor(java.nio.ByteBuffer[].class, String.class, ClassLoader.class).getParameterTypes().length);
        return s.wrong.toString();
    }
}
