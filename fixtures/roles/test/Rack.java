package trial;

final class Rack {
    int free, held, defects, balance;
    int readAvailableUnits() { return free; }
    int readReservedUnits() { return held; }
    int getFaultCount() { return defects; }
    int getUnclassifiedUnits() { return balance; }

    private static void put(Rack r) { r.free += 1; }
    private static void pull(Rack r) { r.free -= 1; }
    private static void assign(Rack r) { r.held += 1; }
    private static void revoke(Rack r) { r.held -= 1; }
    private static void spoil(Rack r) { r.defects += 1; }
    private static void fix(Rack r) { r.defects -= 1; }
    private static void count(Rack r) { r.balance -= 1; }

    void pending(Rack x) {
        pull(x);
    }

    void late(Rack x) {
        put(x);
        revoke(x);
    }
}
