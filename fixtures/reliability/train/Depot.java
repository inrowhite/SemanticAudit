package training;
final class Depot {
    int buffer, quota;
    int readBufferUnits() { return buffer; }
    int readQuotaUnits() { return quota; }
    static void load(Depot d) { d.buffer++; }
    static void unload(Depot d) { d.buffer--; }
    static void restore(Depot d) { d.quota++; }
    static void draw(Depot d) { d.quota--; }

    void pack(Depot d) { load(d); unload(d); }
    void sort(Depot d) { load(d); try { } finally { unload(d); } }
    void ship(Depot d) { Depot t=d; load(t); unload(d); }
    void wrap(Depot d) { load(d); unload(d); return; }
    void rent(Depot d) { draw(d); restore(d); }
    void post(Depot d) { draw(d); Depot t=d; restore(t); }
    void audit(Depot d) { draw(d); try { } finally { restore(d); } }
    void scan(Depot d) { Depot t=d; draw(t); restore(t); }
}
