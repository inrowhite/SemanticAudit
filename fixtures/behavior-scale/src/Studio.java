package scale;

public final class Studio {
    int frames;
    int readFrames() { return frames; }

    static void add(Studio x) { x.frames++; }
    static void add_(Studio x) { x.frames += 1; }
    static void add__(Studio x) { x.frames = x.frames + 1; }

    static void remove(Studio x) { x.frames--; }
    static void remove_(Studio x) { x.frames -= 1; }
    static void remove__(Studio x) { x.frames = x.frames - 1; }

    static void probe(Studio x, Studio y, boolean ok) { if (ok) x.frames--; }
}
