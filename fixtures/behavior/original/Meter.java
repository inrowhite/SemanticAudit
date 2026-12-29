package lab;
public final class Meter {
    int stock;
    long units;
    int readStock(){ return stock; }
    long readUnits(){ return units; }
    static void deposit(Meter m){ m.stock++; }
    static void withdraw(Meter m){ m.stock--; }
    static void add(long ignored, Meter m){ m.units += 1; }
    static void remove(double ignored, Meter m){ m.units = m.units - 1; }
    private void move(Meter a, Meter b){ b.stock = b.stock + 1; }
    static void relay(Meter a, Meter b){ deposit(b); }
    static void dispatch(Meter a, Meter b){ relay(b,a); }
    static void folded(Meter m){ m.stock += 3 - 2; }
    static void other(Meter a, Meter b){ a.stock = b.stock + 1; }
    static void split(Meter m){ m.stock++; m.units--; }
    static void conditional(Meter m, boolean ok){ if(ok) m.stock++; }
    static void doubleStep(Meter m){ m.stock += 2; }
    static void recurse(Meter m){ recurse(m); }
    static Runnable deferred(Meter m){ return () -> m.stock++; }
}
