package scale;

public final class Camera {
    int frames;
    int showFrames() { return frames; }

    static void add(Camera x) { x.frames++; }
    static void add_(Camera x) { x.frames += 1; }
    static void add__(Camera x) { x.frames = x.frames + 1; }

    static void remove(Camera x) { x.frames--; }
    static void remove_(Camera x) { x.frames -= 1; }
    static void remove__(Camera x) { x.frames = x.frames - 1; }

    static void probe(Camera x, Camera y, boolean ok) { x.frames -= 2; }
}
