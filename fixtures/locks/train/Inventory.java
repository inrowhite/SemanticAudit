package sample;

import java.util.concurrent.locks.Lock;

public final class Inventory {
    private int count;

    private void reserve(Lock key) { key.lock(); }
    private void surrender(Lock key) { key.unlock(); }
    private void enter(Lock key) { key.lock(); }
    private void leave(Lock key) { key.unlock(); }

    public void add(Lock key, int n) {
        reserve(key);
        try { count += n; }
        finally { surrender(key); }
    }

    public boolean take(Lock key) {
        reserve(key);
        try {
            if (count == 0) return false;
            count--;
            return true;
        } finally { surrender(key); }
    }

    public int read(Lock key) {
        enter(key);
        try { return count; }
        finally { leave(key); }
    }

    public void reset(Lock key, int n) {
        enter(key);
        try {
            if (n < 0) throw new IllegalArgumentException();
            count = n;
        } finally { leave(key); }
    }
}
