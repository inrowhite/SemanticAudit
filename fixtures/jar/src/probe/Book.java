package probe;

@Deprecated
public final class Book {
    static { System.setProperty("semanticaudit.fixture.initialized", "unexpected"); }

    public interface Reader<T> { T read(T value); }
    public static final class Copy implements Reader<String> {
        public String read(String value) { return value; }
    }

    static int twice(int i) { return i+i; }
    static long twice(long i) { return i+i; }
    static long total(int[] values, Reader<String> reader) {
        long result = 0;
        try {
            for (int value : values) {
                switch (value) {
                    case 0 -> result++;
                    case 7 -> result += twice(value);
                    default -> result += twice((long)value);
                }
            }
            reader.read("ok");
        } catch (IllegalArgumentException e) {
            return -1;
        }
        return result;
    }
    static Runnable deferred() { return () -> twice(3); }
}
