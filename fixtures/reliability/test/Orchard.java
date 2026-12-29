package harvest;
final class Orchard {
    long bufferFruit, quotaBasket, quotaCrate, pollen, seeds, bufferSpare, bufferBin, misc;
    long currentBufferUnits(){return bufferFruit;}
    long currentQuotaUnits(){return quotaBasket;}
    long getBufferUnits(){return quotaCrate;}
    long getQuotaUnits(){return pollen;}
    long readBufferUnits(){return seeds;}
    long fetchBufferUnits(){return bufferSpare;}

    static void pick(Orchard o){o.bufferFruit=o.bufferFruit+1;}
    static void store(Orchard o){o.bufferFruit=o.bufferFruit-1;}
    static void refund(Orchard o){o.quotaBasket=o.quotaBasket+1;}
    static void borrow(Orchard o){o.quotaBasket=o.quotaBasket-1;}
    static void expand(Orchard o){o.quotaCrate=o.quotaCrate+1;}
    static void shrink(Orchard o){o.quotaCrate=o.quotaCrate-1;}
    static void gather(Orchard o){o.pollen=o.pollen+1;}
    static void scatter(Orchard o){o.pollen=o.pollen-1;}
    static void sow(Orchard o){o.seeds=o.seeds+1;}
    static void plant(Orchard o){o.seeds=o.seeds-1;}
    static void reserve(Orchard o){o.bufferSpare=o.bufferSpare+1;}
    static void send(Orchard o){o.bufferSpare=o.bufferSpare-1;}
    long showBufferUnits(){return bufferBin;}
    static void returnBin(Orchard o){o.bufferBin++;}
    static void takeBin(Orchard o){o.bufferBin--;}
    static void count(Orchard o){o.misc=o.misc+1;}
    static void collect(Orchard o,Orchard p){pick(p);}

    void autumn(Orchard o,boolean early){collect(o,o);try{if(early)return;}finally{store(o);}}
    void spring(Orchard o,boolean sunny){pick(o);if(sunny)store(o);}
    void dawn(Orchard o){borrow(o);refund(o);pick(o);store(o);}
    void noon(Orchard o){borrow(o);pick(o);refund(o);}
    void dusk(Orchard o){refund(o);borrow(o);pick(o);store(o);}
    void winter(Orchard o){pick(o);send(o);}
    void frost(Orchard o){pick(o);reserve(o);send(o);}
    void rain(Orchard o){reserve(o);store(o);}
    void shade(Orchard o){shrink(o);expand(o);pick(o);store(o);}
    void cloud(Orchard o){expand(o);shrink(o);reserve(o);send(o);}
    void bloom(Orchard o){gather(o);scatter(o);borrow(o);refund(o);}
    void wilt(Orchard o){scatter(o);gather(o);borrow(o);refund(o);}
    void water(Orchard o){Orchard t=o;sow(o);plant(t);}
    void dry(Orchard o){sow(o);Orchard t=new Orchard();plant(t);}
    void fog(Orchard o,Orchard p){pick(o);store(p);}
    void hail(Orchard o){count(o);pick(o);store(o);}
    void wind(Orchard o){collect(o,o);collect(o,o);store(o);}
    void summer(Orchard o){takeBin(o);returnBin(o);sow(o);plant(o);}
    void mist(Orchard o){pick(o);try{throw new Error();}finally{store(o);}}
}
