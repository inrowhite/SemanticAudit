package study;

final class Dispatch {
    int rigClamps, upperBench, seatCount, halo, rigHooks, seatSpots, prism, waitingArea, pulse;
    int showRigSlots() { return rigClamps; }
    int getSeatCount() { return upperBench; }
    int currentSeatCount() { return seatCount; }
    int showLightChannels() { return halo; }
    int fetchRigSlots() { return rigHooks; }
    int showSeatCount() { return seatSpots; }
    int fetchLightChannels() { return prism; }
    int readQueueDepth() { return waitingArea; }

    static void shine(Dispatch d) { d.rigClamps = d.rigClamps + 1; }
    static void dim(Dispatch d) { d.rigClamps = d.rigClamps - 1; }
    static void hoist(Dispatch d) { d.upperBench = d.upperBench + 1; }
    static void lower(Dispatch d) { d.upperBench = d.upperBench - 1; }
    static void admit(Dispatch d) { d.seatCount = d.seatCount + 1; }
    static void clear(Dispatch d) { d.seatCount = d.seatCount - 1; }
    static void flash(Dispatch d) { d.halo = d.halo + 1; }
    static void darken(Dispatch d) { d.halo = d.halo - 1; }
    static void elevateRig(Dispatch d) { d.rigHooks = d.rigHooks + 1; }
    static void dropRig(Dispatch d) { d.rigHooks = d.rigHooks - 1; }
    static void seatTicket(Dispatch d) { d.seatSpots = d.seatSpots + 1; }
    static void freeTicket(Dispatch d) { d.seatSpots = d.seatSpots - 1; }
    static void beam(Dispatch d) { d.prism = d.prism + 1; }
    static void shade(Dispatch d) { d.prism = d.prism - 1; }
    static void relay(Dispatch d) { beam(d); }
    static void mute(Dispatch d) { shade(d); }
    static void enroll(Dispatch d) { d.waitingArea = d.waitingArea + 1; }
    static void dismiss(Dispatch d) { d.waitingArea = d.waitingArea - 1; }
    static void mark(Dispatch d) { d.pulse = d.pulse + 1; }
    static void wipe(Dispatch d) { d.pulse = d.pulse - 1; }

    void canopy(Dispatch d, boolean stop) {
        shine(d);
        if (stop) return;
        dim(d);
    }
    void hatch(Dispatch d) {
        shine(d);
        try { throw new IllegalArgumentException(); } finally { dim(d); }
    }
    void scaffoldTop(Dispatch d) {
        Dispatch fresh = new Dispatch();
        shine(d); dim(fresh);
    }
    void boxOffice(Dispatch d, boolean standby) {
        hoist(d);
        if (!standby) lower(d);
    }
    void balconyUpper(Dispatch d) {
        Dispatch alias = d;
        hoist(d);
        try { return; } finally { lower(alias); }
    }
    void weekend(Dispatch d, Dispatch reserve) {
        hoist(d); lower(reserve); return;
    }
    void cashier(Dispatch d) {
        admit(d);
        throw new IllegalArgumentException();
    }
    void reception(Dispatch d, boolean refund) {
        admit(d);
        try { if (refund) return; else throw new IllegalStateException(); } finally { clear(d); }
    }
    void foyer(Dispatch d, boolean rush) {
        clear(d); admit(d);
        if (rush) return;
    }

    void publicity(Dispatch d, boolean rotate) {
        flash(d); seatTicket(d);
        if (rotate) freeTicket(d);
        darken(d);
    }
    void studio(Dispatch d, boolean stop) {
        flash(d);
        if (stop) throw new IllegalArgumentException();
        darken(d);
    }
    void foyerWest(Dispatch d, Dispatch remote, boolean live) {
        Dispatch panel = live ? d : remote;
        flash(panel);
        try { return; } finally { darken(panel); }
    }
    void rigDesk(Dispatch d) {
        elevateRig(d);
        Dispatch fresh = new Dispatch();
        dropRig(fresh);
    }
    void gallerySouth(Dispatch d) {
        elevateRig(d);
        dropRig(d);
        return;
    }
    void panel(Dispatch d, boolean blank) {
        elevateRig(d);
        try { if (blank) return; dropRig(d); }
        finally { if (blank) return; }
    }
    void floorLift(Dispatch d) {
        seatTicket(d);
        try { throw new IllegalStateException(); } finally { freeTicket(d); }
    }
    void floorDrop(Dispatch d) {
        seatTicket(d);
        freeTicket(new Dispatch());
    }
    void floorCheck(Dispatch d, Runnable service) {
        seatTicket(d); service.run(); freeTicket(d);
    }
    void spotlight(Dispatch d, boolean request) {
        relay(d);
        if (request) mute(d);
    }
    void sidePanel(Dispatch d) {
        Dispatch pane = d;
        relay(pane);
        mute(d);
        return;
    }
    void mainPanel(Dispatch d) {
        relay(d); return;
    }
    void gauge(Dispatch d, boolean active) {
        if (active) mark(d);
        wipe(d);
    }
}
