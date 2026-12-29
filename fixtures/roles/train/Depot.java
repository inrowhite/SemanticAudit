package supply;

final class Depot {
    int free, held, broken;

    int getAvailableUnits() { return free; }
    int getReservedUnits() { return held; }
    int getDamagedUnits() { return broken; }

    static void receive(Depot d) { d.free++; }
    static void withdraw(Depot d) { d.free--; }
    static void retain(Depot d) { ++d.held; }
    static void release(Depot d) { --d.held; }
    static void reject(Depot d) { d.broken += 1; }
    static void repair(Depot d) { d.broken -= 1; }

    void allocate(Depot d) {
        withdraw(d);
        retain(d);
    }

    void pick(Depot d, boolean ready) {
        if (!ready) return;
        withdraw(d);
        retain(d);
    }

    void book(Depot d) {
        withdraw(d);
        try { return; } finally { retain(d); }
    }

    void restore(Depot d) {
        release(d);
        receive(d);
    }

    void cancel(Depot d, boolean retry) {
        release(d);
        try { if (retry) return; } finally { receive(d); }
    }

    void returnLot(Depot d) {
        Depot alias = d;
        release(alias);
        receive(d);
    }
}
