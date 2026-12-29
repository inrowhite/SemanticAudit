package scale;

// Each nested class is a separate scenario. None of these methods run.
final class Workflows {
    static final class Complete {
        static void task0(Press x0, Copier x1) {
            Press.add(x0); Press.add_(x0); Press.add__(x0);
            Press.remove(x0); Press.remove_(x0); Press.remove__(x0);
            Copier.add(x1); Copier.add_(x1); Copier.add__(x1);
            Copier.remove(x1); Copier.remove_(x1); Copier.remove__(x1);
        }
        static void task1(Orchard x0, Basket x1) {
            Orchard.add(x0); Orchard.add_(x0); Orchard.add__(x0);
            Orchard.remove(x0); Orchard.remove_(x0); Orchard.remove__(x0);
            Basket.add(x1); Basket.add_(x1); Basket.add__(x1);
            Basket.remove(x1); Basket.remove_(x1); Basket.remove__(x1);
        }
        static void task2(Studio x0, Camera x1) {
            Studio.add(x0); Studio.add_(x0); Studio.add__(x0);
            Studio.remove(x0); Studio.remove_(x0); Studio.remove__(x0);
            Camera.add(x1); Camera.add_(x1); Camera.add__(x1);
            Camera.remove(x1); Camera.remove_(x1); Camera.remove__(x1);
        }
    }
    static final class Sparse {
        static void task0(Press x0, Copier x1) {
            Press.add(x0); Press.add_(x0); Press.add__(x0);
            Press.remove(x0); Press.remove_(x0); Press.remove__(x0);
            Copier.add(x1); Copier.add_(x1); Copier.add__(x1);
            Copier.remove(x1); Copier.remove_(x1); Copier.remove__(x1);
        }
        static void task1(Orchard x0) {
            Orchard.add(x0); Orchard.add_(x0); Orchard.add__(x0);
            Orchard.remove(x0); Orchard.remove_(x0); Orchard.remove__(x0);
        }
        static void task2(Studio x0, Camera x1) {
            Studio.add(x0); Studio.add_(x0); Studio.add__(x0);
            Studio.remove(x0); Studio.remove_(x0); Studio.remove__(x0);
            Camera.add(x1); Camera.add_(x1); Camera.add__(x1);
            Camera.remove(x1); Camera.remove_(x1); Camera.remove__(x1);
        }
    }
    static final class Mixed {
        static void task0(Press x0, Copier x1) {
            Press.add(x0); Press.add_(x0); Press.add__(x0);
            Press.remove(x0); Press.remove_(x0); Press.remove__(x0);
            Copier.add(x1); Copier.add_(x1); Copier.add__(x1);
            Copier.remove(x1); Copier.remove_(x1); Copier.remove__(x1);
        }
        static void task1(Orchard x0, Basket x1) {
            Orchard.add(x0); Orchard.add_(x0); Orchard.add__(x0);
            Orchard.remove(x0); Orchard.remove_(x0); Orchard.remove__(x0);
            Basket.add(x1); Basket.add_(x1); Basket.add__(x1);
            Basket.remove(x1); Basket.remove_(x1); Basket.remove__(x1);
        }
        static void task2(Studio x0, Camera x1) {
            Studio.add(x0); Studio.add_(x0); Studio.add__(x0);
            Studio.remove(x0); Studio.remove_(x0); Studio.remove__(x0);
            Camera.add(x1); Camera.add_(x1); Camera.add__(x1);
            Camera.remove(x1); Camera.remove_(x1); Camera.remove__(x1);
        }
        static void task3(Press x0, Orchard x1) {
            Press.add(x0); Press.add_(x0); Press.add__(x0);
            Press.remove(x0); Press.remove_(x0); Press.remove__(x0);
            Orchard.add(x1); Orchard.add_(x1); Orchard.add__(x1);
            Orchard.remove(x1); Orchard.remove_(x1); Orchard.remove__(x1);
        }
    }
    static final class Misleading {
        static void task0(Press x0, Copier x1) {
            Press.add(x0); Press.add_(x0); Press.add__(x0);
            Press.remove(x0); Press.remove_(x0); Press.remove__(x0);
            Copier.add(x1); Copier.add_(x1); Copier.add__(x1);
            Copier.remove(x1); Copier.remove_(x1); Copier.remove__(x1);
        }
        static void task1(Orchard x0) {
            Orchard.add(x0); Orchard.add_(x0); Orchard.add__(x0);
            Orchard.remove(x0); Orchard.remove_(x0); Orchard.remove__(x0);
        }
        static void task2(Studio x0, Camera x1, Basket x2) {
            Studio.add(x0); Studio.add_(x0); Studio.add__(x0);
            Studio.remove(x0); Studio.remove_(x0); Studio.remove__(x0);
            Camera.add(x1); Camera.add_(x1); Camera.add__(x1);
            Camera.remove(x1); Camera.remove_(x1); Camera.remove__(x1);
            Basket.add(x2); Basket.add_(x2); Basket.add__(x2);
            Basket.remove(x2); Basket.remove_(x2); Basket.remove__(x2);
        }
    }
}
