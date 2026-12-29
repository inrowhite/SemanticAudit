package study;

final class Dispatch {
    int lightFaders, rigHooks, seatCount;

    int readLightChannels() { return lightFaders; }
    int readRigSlots() { return rigHooks; }
    int readSeatCount() { return seatCount; }

    static void shine(Dispatch d) { d.lightFaders++; }
    static void dim(Dispatch d) { d.lightFaders--; }
    static void hoist(Dispatch d) { d.rigHooks++; }
    static void lower(Dispatch d) { d.rigHooks--; }
    static void admit(Dispatch d) { d.seatCount++; }
    static void clear(Dispatch d) { d.seatCount--; }

    void rehearsal(Dispatch d) { shine(d); dim(d); }
    void prologue(Dispatch d, boolean ready) {
        if (ready) { shine(d); dim(d); }
    }
    void intermission(Dispatch d, boolean delay) {
        if (delay) return;
        shine(d); dim(d);
    }
    void matinee(Dispatch d, boolean available) {
        if (!available) return;
        shine(d); dim(d);
    }
    void encore(Dispatch d, boolean repeat) {
        shine(d);
        try { if (repeat) return; } finally { dim(d); }
    }
    void solo(Dispatch d, boolean cancel) {
        shine(d);
        try { if (cancel) throw new IllegalStateException(); } finally { dim(d); }
    }
    void closing(Dispatch d) {
        Dispatch desk = d;
        shine(desk); dim(d);
    }
    void gallery(Dispatch d) {
        shine(d);
        Dispatch copy = d;
        dim(copy);
    }
    void interval(Dispatch d, boolean open) {
        if (!open) { shine(d); dim(d); }
    }
    void stairs(Dispatch d, boolean exit, boolean busy) {
        if (exit && !busy) { shine(d); dim(d); }
    }
    void lobby(Dispatch d, boolean sale, boolean pause) {
        if (sale || pause) return;
        shine(d); dim(d);
    }
    void shadow(Dispatch d, boolean enabled) {
        if (enabled) {
            Dispatch active = d;
            shine(active); dim(active);
        }
    }
    void velvet(Dispatch d, boolean moved) {
        shine(d);
        try { if (!moved) return; } finally { dim(d); }
    }
    void sunrise(Dispatch d, boolean attend, boolean late) {
        if (!attend) return;
        shine(d);
        try { if (late) return; } finally { dim(d); }
    }
    void sunset(Dispatch d, boolean finish, boolean rain) {
        if (finish) {
            shine(d);
            try { if (rain) return; } finally { dim(d); }
        }
    }
    void wedge(Dispatch d, Dispatch spare, boolean swap) {
        Dispatch desk = swap ? spare : d;
        shine(desk); dim(desk);
    }
    void balcony(Dispatch d, boolean blocked) {
        Dispatch desk = d;
        if (blocked) return;
        shine(d); dim(desk);
    }
    void lobbyEast(Dispatch d, boolean busy) {
        shine(d);
        Dispatch desk = d;
        try { if (busy) return; } finally { dim(desk); }
    }
    void loft(Dispatch d, boolean ready) {
        if (ready) {
            shine(d);
            Dispatch copy = d;
            dim(copy);
        }
    }
    void dress(Dispatch d, boolean stop, boolean rare) {
        shine(d);
        try { if (stop || rare) return; } finally { dim(d); }
    }
    void backRow(Dispatch d, boolean done) {
        Dispatch panel = d;
        shine(panel);
        try { if (done) throw new IllegalArgumentException(); } finally { dim(d); }
    }

    void rails(Dispatch d) {
        hoist(d);
        try { return; } finally { lower(d); }
    }
    void backcloth(Dispatch d, boolean clear) {
        if (!clear) throw new IllegalStateException();
        hoist(d); lower(d);
    }
    void eastWing(Dispatch d, boolean active, boolean unlocked) {
        if (active && unlocked) { hoist(d); lower(d); }
    }
    void westWing(Dispatch d, boolean late, boolean stuck) {
        if (late) return;
        if (stuck) return;
        hoist(d); lower(d);
    }
    void scaffold(Dispatch d, boolean install) {
        if (!install) return;
        Dispatch desk = d;
        hoist(desk); lower(d);
    }
    void sweep(Dispatch d, boolean day) {
        if (day) {
            hoist(d);
            try { return; } finally { lower(d); }
        }
    }
    void center(Dispatch d, boolean ok) {
        hoist(d);
        try { if (!ok) throw new IllegalStateException(); } finally { lower(d); }
    }

    void ticketOffice(Dispatch d, boolean standby, boolean seated) {
        if (standby || seated) { admit(d); clear(d); }
    }
    void usher(Dispatch d, boolean active) {
        if (active) return;
        Dispatch desk = d;
        admit(d); clear(desk);
    }
    void guestList(Dispatch d, boolean vip, boolean member) {
        if (!vip && !member) return;
        admit(d); clear(d);
    }
}
