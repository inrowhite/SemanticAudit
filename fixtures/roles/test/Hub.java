package trial;

final class Hub {
    int freeItems, heldItems, broken, noise;
    int availableUnitsToday() { return this.freeItems; }
    int reservedUnitsToday() { return this.heldItems; }
    int getDamagedUnits() { return this.broken; }

    private void unload(Hub x) { ++x.freeItems; }
    private void load(Hub x) { --x.freeItems; }
    private void stage(Hub x) { x.heldItems++; }
    private void unstage(Hub x) { x.heldItems--; }
    private void split(Hub x) { ++x.broken; }
    private void join(Hub x) { --x.broken; }
    private void ping(Hub x) { ++x.noise; }

    void ship(Hub x, boolean fault) {
        load(x);
        try { if (fault) throw new IllegalStateException(); }
        finally { stage(x); }
    }

    void voidOrder(Hub x) {
        unstage(x);
    }
}
