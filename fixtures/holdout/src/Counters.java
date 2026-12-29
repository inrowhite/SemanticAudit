package holdout;

final class Loom {
    int amount;
    int getAmount() { return amount; }
    static void grow(Loom x) { x.amount++; }
    static void shrink(Loom x) { x.amount--; }
}

final class Spool {
    int length;
    int getLength() { return length; }
    static void grow(Spool x) { x.length += 1; }
    static void shrink(Spool x) { x.length -= 1; }
}

final class Choir {
    int amount;
    int getAmount() { return amount; }
    static void grow(Choir x) { x.amount++; }
    static void shrink(Choir x) { x.amount--; }
}

final class Band {
    int amount;
    int getAmount() { return amount; }
    static void grow(Band x) { x.amount += 1; }
    static void shrink(Band x) { x.amount -= 1; }
}

final class Tray {
    int dots;
    int getDots() { return dots; }
    static void grow(Tray x) { x.dots++; }
    static void shrink(Tray x) { x.dots--; }
}

final class Box {
    int dots;
    int getDots() { return dots; }
    static void grow(Box x) { x.dots += 1; }
    static void shrink(Box x) { x.dots -= 1; }
}

final class Map {
    int cells;
    int getCells() { return cells; }
    static void grow(Map x) { x.cells++; }
    static void shrink(Map x) { x.cells--; }
}

final class Board {
    int tiles;
    int getTiles() { return tiles; }
    static void grow(Board x) { x.tiles += 1; }
    static void shrink(Board x) { x.tiles -= 1; }
}

final class Tasks {
    static void wind(Loom a, Spool b) {
        Loom.grow(a);
        Loom.grow(a);
        Spool.grow(b);
        Loom.shrink(a);
        Spool.shrink(b);
    }
    static void sing(Choir c, Band d, Tray e) {
        Choir.grow(c);
        Band.grow(d);
        Tray.grow(e);
        Choir.shrink(c);
        Band.shrink(d);
    }
    static void sort(Tray e, Box f) {
        Tray.shrink(e);
        Box.grow(f);
        Box.shrink(f);
    }
    static void paint(Map g, Board h, Loom a) {
        Map.grow(g);
        Board.grow(h);
        Map.shrink(g);
        Loom.shrink(a);
    }
}
