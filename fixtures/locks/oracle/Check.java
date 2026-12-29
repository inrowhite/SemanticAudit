package sample;

import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

public final class Check {
    private static void check(String name, boolean throwsArgument, int held,
                              Consumer<ReentrantLock> action) {
        ReentrantLock lock = new ReentrantLock();
        boolean thrown = false;
        try {
            action.accept(lock);
        } catch (IllegalArgumentException e) {
            thrown = true;
        }
        int depth = lock.getHoldCount();
        while (lock.isHeldByCurrentThread()) lock.unlock();
        if (depth != held || thrown != throwsArgument)
            throw new AssertionError(name + " depth=" + depth + " thrown=" + thrown);
        System.out.println("PASS " + name);
    }

    public static void main(String[] args) {
        Inventory i = new Inventory();
        check("add", false, 0, k -> i.add(k, 2));
        check("take", false, 0, k -> i.take(k));
        check("read", false, 0, k -> i.read(k));
        check("reset", true, 0, k -> i.reset(k, -1));
        Counter c = new Counter();
        for (boolean b : new boolean[]{false, true}) {
            check("adjust " + b, false, b ? 1 : 0, k -> c.adjust(k, b));
            check("replace " + b, b, b ? 1 : 0, k -> c.replace(k, b));
            check("snapshot " + b, false, 0, k -> c.snapshot(k, b));
            check("update " + b, b, 0, k -> c.update(k, b));
        }
        check("clear", false, 1, c::clear);
        check("rotate", false, 1, c::rotate);
    }
}
