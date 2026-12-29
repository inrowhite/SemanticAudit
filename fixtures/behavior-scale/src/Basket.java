package scale;

public final class Basket {
    int fruit;
    int getFruit() { return fruit; }

    static void add(Basket x) { x.fruit++; }
    static void add_(Basket x) { x.fruit += 1; }
    static void add__(Basket x) { x.fruit = x.fruit + 1; }

    static void remove(Basket x) { x.fruit--; }
    static void remove_(Basket x) { x.fruit -= 1; }
    static void remove__(Basket x) { x.fruit = x.fruit - 1; }

    static void probe(Basket x, Basket y, boolean ok) { x.fruit = y.fruit + 1; }
}
