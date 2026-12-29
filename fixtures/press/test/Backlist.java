package press;

final class Slip { int sheets, labels, scraps, credits; }
final class Legacy {
    static void issue(Slip s) { s.sheets++; }
    static void mark(Slip s) { s.labels++; }
}

final class Backlist {
    void retry(Slip s, boolean cancelled) {
        Legacy.issue(s);
        if (cancelled) throw new IllegalArgumentException();
        Legacy.mark(s);
    }

    void insert(Slip s) {
        Slip alias = s;
        Legacy.issue(s);
        Legacy.mark(alias);
    }

    void late(Slip s) {
        Legacy.issue(s);
    }
}
