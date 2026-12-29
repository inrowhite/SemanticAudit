package study;

final class Dispatch {
    int booth, ramp;
    int getLightChannels() { return booth; }
    int getRigSlots() { return ramp; }

    static void focus(Dispatch d) { d.booth += 1; }
    static void fade(Dispatch d) { d.booth -= 1; }
    static void raise(Dispatch d) { d.ramp += 1; }
    static void land(Dispatch d) { d.ramp -= 1; }

    void audition(Dispatch d, boolean postpone) {
        if (postpone) { return; } else { focus(d); fade(d); }
    }
    void pit(Dispatch d, boolean stop) {
        if (stop) { focus(d); return; } else { return; }
    }
    void apron(Dispatch d, boolean stop) {
        if (stop) { throw new IllegalStateException(); } else { raise(d); land(d); }
    }
    void orchestra(Dispatch d, boolean cue) {
        if (cue) { raise(d); throw new IllegalStateException(); } else { return; }
    }
}
