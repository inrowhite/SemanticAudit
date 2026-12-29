package press;

final class Slip { int sheets, labels, scraps, credits; }
final class Legacy {
    static void issue(Slip s) { s.sheets++; }
    static void mark(Slip s) { s.labels++; }
}

final class Press {
    private void print(Slip x) { ++x.sheets; }
    private void stamp(Slip x) { ++x.labels; }
    private void spoil(Slip x) { x.scraps++; }
    private void refund(Slip x) { x.credits--; }
    private void discard(Slip x) { x.scraps += 1; }
    private void settle(Slip x) { x.credits -= 1; }

    void cover(Slip x) {
        print(x);
        stamp(x);
    }

    boolean proof(Slip x, boolean accepted) {
        print(x);
        try { return accepted; }
        finally { stamp(x); }
    }

    void leaflet(Slip x, boolean ready) {
        if (ready) {
            print(x);
            stamp(x);
        }
    }

    void edition(Slip x) {
        Slip route = x;
        print(route);
        stamp(x);
    }

    void archive(Slip s) {
        Legacy.issue(s);
        try { return; }
        finally { Legacy.mark(s); }
    }

    void trim(Slip x) {
        spoil(x);
        refund(x);
    }

    void offcut(Slip x, boolean flag) {
        spoil(x);
        try { if (flag) return; }
        finally { refund(x); }
    }

    void misfeed(Slip x, boolean failed) {
        if (!failed) return;
        discard(x);
        settle(x);
    }

    void reject(Slip x, boolean failed) {
        discard(x);
        try { if (failed) throw new IllegalStateException(); }
        finally { settle(x); }
    }
}
