package scale;

public final class Copier {
    int stock;
    int getBalance() { return stock; }

    static void add(Copier x) { x.stock++; }
    static void add_(Copier x) { x.stock += 1; }
    static void add__(Copier x) { x.stock = x.stock + 1; }

    static void remove(Copier x) { x.stock--; }
    static void remove_(Copier x) { x.stock -= 1; }
    static void remove__(Copier x) { x.stock = x.stock - 1; }

    static void probe(Copier x, Copier y, boolean ok) { x.stock++; x.stock--; }
}
