package press;

final class Ticket { long sheets, labels, scraps, credits, impressions; }
final class Digital {
    private void run(Ticket job) { job.sheets = job.sheets + 1; }
    private void tag(Ticket job) { job.labels = job.labels + 1; }
    private void bin(Ticket job) { job.scraps = job.scraps + 1; }
    private void adjust(Ticket job) { job.credits = job.credits - 1; }
    private void emboss(Ticket job) { job.impressions = job.impressions + 1; }

    void express(Ticket t, boolean hold) {
        run(t);
        if (hold) return;
        tag(t);
    }

    void poster(Ticket t, boolean fault) {
        Ticket destination = t;
        run(t);
        try { if (fault) throw new IllegalStateException(); }
        finally { tag(destination); }
    }

    void reroute(Ticket t) {
        Ticket spare = new Ticket();
        run(t);
        tag(spare);
    }

    void backwards(Ticket t) {
        adjust(t);
        bin(t);
    }

    void damaged(Ticket t, boolean fault) {
        bin(t);
        if (fault) throw new IllegalArgumentException();
        adjust(t);
    }

    void combined(Ticket t) {
        bin(t);
        run(t);
        adjust(t);
        tag(t);
    }

    void orphan(Ticket t) {
        tag(t);
    }

    void renamed(Ticket t) {
        emboss(t);
    }
}
