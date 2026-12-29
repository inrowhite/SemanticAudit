package org.semanticaudit.cluster;

import java.util.*;
import org.semanticaudit.semantic.Features;

/** Exact complete linkage. Counters are opt-in, local to the calling thread and never serialized. */
public final class CompleteLinkage {
    private CompleteLinkage() {}

    public static final long MAX_CACHE_BYTES = 16L << 20;
    public record Stats(long cosines, long comparisons, long cacheBytes, int fallbacks, int fits) {}

    private static final class Counters {
        long cosines, comparisons, peak;
        int fallbacks, fits;
    }
    private static final ThreadLocal<Counters> COUNTERS = new ThreadLocal<>();

    public static void startCounting() {
        if (COUNTERS.get() != null) throw new IllegalStateException("Already counting linkage operations");
        COUNTERS.set(new Counters());
    }

    public static Stats stopCounting() {
        var c = COUNTERS.get();
        if (c == null) throw new IllegalStateException("Not counting linkage operations");
        COUNTERS.remove();
        return new Stats(c.cosines, c.comparisons, c.peak, c.fallbacks, c.fits);
    }

    static SortedMap<String,List<String>> fit(double cutoff, SortedMap<String,SortedMap<String,Double>> vectors,
                                             SortedMap<String,Integer> directions) {
        String strategy = System.getProperty("semanticaudit.linkage", "reference");
        if (!strategy.equals("reference") && !strategy.equals("cached"))
            throw new IllegalArgumentException("semanticaudit.linkage must be reference or cached");
        var c = COUNTERS.get();
        if (c != null) c.fits++;
        var groups = new TreeMap<String,List<String>>();
        for (String id : vectors.keySet()) groups.put(id, List.of(id));
        if (strategy.equals("cached")) {
            long limit = Long.parseLong(System.getProperty("semanticaudit.linkage.maxBytes",
                    Long.toString(MAX_CACHE_BYTES)));
            if (limit < 0) throw new IllegalArgumentException("Negative linkage cache budget");
            int n = groups.size();
            if (n < 2) return groups;
            long bytes = Cache.bytes(n);
            if (bytes <= Math.min(limit,MAX_CACHE_BYTES) && cutoff > -1) {
                if (c != null) c.peak = Math.max(c.peak, bytes);
                new Cache(n).fit(groups, vectors, directions, cutoff, c);
                return groups;
            }
            if (c != null) c.fallbacks++;
        }
        reference(groups, vectors, directions, cutoff, c);
        return groups;
    }

    // Keep the original sorted traversal as the independent reference and memory fallback.
    private static void reference(TreeMap<String,List<String>> groups,
                                  SortedMap<String,SortedMap<String,Double>> vectors,
                                  SortedMap<String,Integer> directions, double cutoff, Counters c) {
        while (groups.size() > 1) {
            String left = null, right = null;
            double best = -1;
            for (String a : groups.keySet()) {
                for (String b : groups.tailMap(a, false).keySet()) {
                    if (!Objects.equals(directions.get(a), directions.get(b))) continue;
                    if (c != null) c.comparisons++;
                    double similarity = 1;
                    for (var x : groups.get(a)) for (var y : groups.get(b)) {
                        if (c != null) c.cosines++;
                        similarity = Math.min(similarity, Features.cosine(vectors.get(x), vectors.get(y)));
                    }
                    if (similarity > best) {
                        best = similarity;
                        left = a;
                        right = b;
                    }
                }
            }
            if (best < cutoff) break;
            merge(groups, left, right);
        }
    }

    private static void merge(TreeMap<String,List<String>> groups, String left, String right) {
        var merged = new ArrayList<>(groups.get(left));
        merged.addAll(groups.remove(right));
        groups.put(left, List.copyOf(merged));
    }

    private static final class Cache {
        private final int n;
        // score[a*n+b] uses every member of a as the first cosine operand.
        private final double[] score;
        // One live entry per eligible unordered pair. No queue of stale versions.
        private final int[] heap, position;
        private int size;

        private static long bytes(long n) {
            if (n*n > MAX_CACHE_BYTES / Double.BYTES) return Long.MAX_VALUE;
            return n*n*(Double.BYTES + Integer.BYTES) + (n*(n-1)/2 + 1)*Integer.BYTES;
        }

        private Cache(int n) {
            this.n = n;
            score = new double[n*n];
            position = new int[n*n];
            heap = new int[n*(n-1)/2+1];
        }

        private void fit(TreeMap<String,List<String>> groups, SortedMap<String,SortedMap<String,Double>> vectors,
                         SortedMap<String,Integer> directions, double cutoff, Counters c) {
            String[] ids = groups.keySet().toArray(String[]::new);
            for (int i=0; i<n; i++) for (int j=i+1; j<n; j++) {
                if (!Objects.equals(directions.get(ids[i]), directions.get(ids[j]))) continue;
                var a = vectors.get(ids[i]);
                var b = vectors.get(ids[j]);
                // The stream sum in cosine can round differently after swapping sparse operands.
                score[i*n+j] = Features.cosine(a,b);
                score[j*n+i] = Features.cosine(b,a);
                if (c != null) { c.cosines += 2; c.comparisons++; }
                if (score[i*n+j] >= cutoff) set(++size, i*n+j);
            }
            for (int k=size/2; k>0; k--) down(k);
            while (size > 0) {
                int left = heap[1]/n, right = heap[1]%n;
                remove(heap[1]);
                merge(groups, ids[left], ids[right]);
                ids[right] = null;
                for (int k=0; k<n; k++) {
                    if (k == left || ids[k] == null || !Objects.equals(directions.get(ids[left]), directions.get(ids[k])))
                        continue;
                    remove(pair(k,right));
                    // Only the surviving row and column change. In particular left < k < right
                    // needs right -> k, regardless of which orientation was eligible in the heap.
                    score[left*n+k] = Math.min(score[left*n+k], score[right*n+k]);
                    score[k*n+left] = Math.min(score[k*n+left], score[k*n+right]);
                    if (c != null) c.comparisons++;
                    int p = pair(k,left);
                    // The old left pair can only decrease. An absent pair cannot become eligible.
                    if (position[p] == 0) continue;
                    if (score[p] >= cutoff) down(position[p]);
                    else remove(p);
                }
            }
        }

        private int pair(int a, int b) {
            return Math.min(a,b)*n + Math.max(a,b);
        }

        private boolean higher(int a, int b) {
            // Row-major pair keys reproduce the reference's first maximum, including +/- zero.
            return score[a] > score[b] || score[a] == score[b] && a < b;
        }

        private void set(int i, int pair) {
            heap[i] = pair;
            position[pair] = i;
        }

        private void down(int i) {
            int p = heap[i];
            while (i*2 <= size) {
                int child = i*2;
                if (child < size && higher(heap[child+1], heap[child])) child++;
                if (!higher(heap[child], p)) break;
                set(i, heap[child]);
                i = child;
            }
            set(i,p);
        }

        private void remove(int pair) {
            int i = position[pair];
            if (i == 0) return;
            position[pair] = 0;
            int last = heap[size--];
            if (i > size) return;
            while (i > 1 && higher(last,heap[i/2])) {
                set(i,heap[i/2]);
                i /= 2;
            }
            set(i,last);
            down(i);
        }
    }
}
