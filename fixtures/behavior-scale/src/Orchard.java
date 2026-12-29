package scale;

public final class Orchard {
    int stock;
    int showBalance() { return stock; }

    static void add(Orchard x) { x.stock++; }
    static void add_(Orchard x) { x.stock += 1; }
    static void add__(Orchard x) { x.stock = x.stock + 1; }

    static void remove(Orchard x) { x.stock--; }
    static void remove_(Orchard x) { x.stock -= 1; }
    static void remove__(Orchard x) { x.stock = x.stock - 1; }

    static void probe(Orchard x, Orchard y, boolean ok) { x.stock += 2; }
}
