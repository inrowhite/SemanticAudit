package trial;

final class Bin {
    long stock, picked, rejects;
    long availableUnits() { return stock; }
    long reservedUnits() { return picked; }
    long damagedUnits() { return rejects; }

    static void addStock(Bin x) { x.stock = x.stock + 1; }
    static void takeStock(Bin x) { x.stock = x.stock - 1; }
    static void addPick(Bin x) { x.picked = x.picked + 1; }
    static void takePick(Bin x) { x.picked = x.picked - 1; }
    static void addReject(Bin x) { x.rejects = x.rejects + 1; }
    static void takeReject(Bin x) { x.rejects = x.rejects - 1; }

    void route(Bin x, boolean stop) {
        takeStock(x);
        if (stop) return;
        addPick(x);
    }

    void reverse(Bin x) {
        Bin destination = x;
        takePick(x);
        addStock(destination);
    }
}
