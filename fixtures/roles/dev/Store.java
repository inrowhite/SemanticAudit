package preview;

final class Store {
    long balance, held, faults, misc;
    long readAvailableUnits() { return this.balance; }
    long readReservedUnits() { return this.held; }
    long readDamagedUnits() { return this.faults; }

    static void deposit(Store x) { x.balance += 1; }
    static void collect(Store x) { x.balance -= 1; }
    static void place(Store x) { x.held += 1; }
    static void drop(Store x) { x.held -= 1; }
    static void dent(Store x) { x.faults++; }
    static void mend(Store x) { x.faults--; }
    static void observe(Store x) { x.misc++; }
}
