package scale;

public final class Press {
    int stock;
    int readBalance() { return stock; }

    static void add(Press x) { x.stock++; }
    static void add_(Press x) { x.stock += 1; }
    static void add__(Press x) { x.stock = x.stock + 1; }

    static void remove(Press x) { x.stock--; }
    static void remove_(Press x) { x.stock -= 1; }
    static void remove__(Press x) { x.stock = x.stock - 1; }

    static void probe(Press x, Press y, boolean ok) { if (ok) x.stock++; }
}
