package sample;

import java.util.concurrent.locks.Lock;

public final class Counter {
    private int value;

    private void pin(Lock key) { key.lock(); }
    private void unpin(Lock key) { key.unlock(); }
    private void claim(Lock key) { key.lock(); }
    private void yieldKey(Lock key) { key.unlock(); }

    public void adjust(Lock key, boolean skip) {
        pin(key);
        if (skip) return;
        value++;
        unpin(key);
    }

    public void replace(Lock key, boolean invalid) {
        claim(key);
        if (invalid) throw new IllegalArgumentException();
        value = 0;
        yieldKey(key);
    }

    public int snapshot(Lock key, boolean empty) {
        Lock alias = key;
        pin(key);
        try { return empty ? 0 : value; }
        finally { unpin(alias); }
    }

    public void update(Lock key, boolean invalid) {
        claim(key);
        try {
            if (invalid) throw new IllegalArgumentException();
            value++;
        } finally { yieldKey(key); }
    }

    public void rotate(Lock first) {
        Lock second = new java.util.concurrent.locks.ReentrantLock();
        pin(first);
        pin(second);
        unpin(second);
    }

    public void clear(Lock key) {
        claim(key);
        value = 0;
    }
}
