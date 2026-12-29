package lab;
public final class Meter {
    int a1;
    long b2;
    int z0(){ return a1; }
    long z1(){ return b2; }
    static void z2(Meter m){ m.a1++; }
    static void z3(Meter m){ m.a1--; }
    static void z4(long ignored, Meter m){ m.b2 += 1; }
    static void z5(double ignored, Meter m){ m.b2 = m.b2 - 1; }
    private void z6(Meter a, Meter b){ b.a1 = b.a1 + 1; }
    static void z7(Meter a, Meter b){ z2(b); }
    static void z8(Meter a, Meter b){ z7(b,a); }
    static void z9(Meter m){ m.a1 += 3 - 2; }
    static void z10(Meter a, Meter b){ a.a1 = b.a1 + 1; }
    static void z11(Meter m){ m.a1++; m.b2--; }
    static void z12(Meter m, boolean ok){ if(ok) m.a1++; }
    static void z13(Meter m){ m.a1 += 2; }
    static void z14(Meter m){ z14(m); }
    static Runnable z15(Meter m){ return () -> m.a1++; }
}
