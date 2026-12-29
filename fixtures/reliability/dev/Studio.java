package calibration;
final class Studio {
    int bufferFrames, quotaPass, bufferFilm, reels, prints;
    int getBufferUnits() { return bufferFrames; }
    int getQuotaUnits() { return quotaPass; }
    int showQuotaUnits() { return bufferFilm; }
    int showBufferUnits() { return reels; }
    int fetchBufferUnits() { return prints; }
    static void put(Studio s) { s.bufferFrames+=1; }
    static void drop(Studio s) { s.bufferFrames-=1; }
    static void stamp(Studio s) { s.quotaPass+=1; }
    static void peel(Studio s) { s.quotaPass-=1; }
    static void save(Studio s) { s.bufferFilm+=1; }
    static void erase(Studio s) { s.bufferFilm-=1; }
    static void open(Studio s) { s.reels+=1; }
    static void close(Studio s) { s.reels-=1; }
    static void press(Studio s) { s.prints+=1; }
    static void clear(Studio s) { s.prints-=1; }

    void preview(Studio s,boolean run) { if(run){put(s);drop(s);} }
    void check(Studio s,boolean run) { if(run){stamp(s);peel(s);} }
    void clip(Studio s,boolean run) { if(run){save(s);erase(s);} }
    void crop(Studio s,boolean run) { if(run){erase(s);save(s);} }
    void play(Studio s,boolean run) { if(run){open(s);close(s);} }
    void print(Studio s,boolean run) { if(run){clear(s);press(s);} }
    void edit(Studio s,boolean run) { if(run){put(s);close(s);} }
    void finalizePrint(Studio s,boolean run) { if(run){press(s);} }
}
