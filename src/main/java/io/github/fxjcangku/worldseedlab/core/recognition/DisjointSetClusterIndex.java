package io.github.fxjcangku.worldseedlab.core.recognition;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * P46 Order-Invariant Spatial Disjoint-Set Union (Union-Find) Cluster Index.
 *
 * <p>Fixes the order-dependent bridging split defect in {@code CandidateClusterIndex}:
 * when chunk (2,0) arrives after (0,0) and (4,0), both components are merged via
 * union-by-rank + path compression and anchored to a deterministic minimum ChunkPos.
 */
public final class DisjointSetClusterIndex {

    private final int neighborRadius;
    private final Map<String, Map<Long, Integer>> kindGrids = new HashMap<>();
    private final List<Integer> parent = new ArrayList<>();
    private final List<Integer> rank = new ArrayList<>();
    private final List<ChunkCoord> canonicalAnchor = new ArrayList<>();

    public record ChunkCoord(int chunkX, int chunkZ) implements Comparable<ChunkCoord> {
        @Override
        public int compareTo(ChunkCoord o) {
            int cx = Integer.compare(this.chunkX, o.chunkX);
            return cx != 0 ? cx : Integer.compare(this.chunkZ, o.chunkZ);
        }
    }

    public DisjointSetClusterIndex() {
        this(2);
    }

    public DisjointSetClusterIndex(int neighborRadius) {
        if (neighborRadius < 1 || neighborRadius > 8) {
            throw new IllegalArgumentException("neighborRadius must be in 1..8");
        }
        this.neighborRadius = neighborRadius;
    }

    public int add(String kind, int chunkX, int chunkZ) {
        Objects.requireNonNull(kind, "kind");
        Map<Long, Integer> grid = kindGrids.computeIfAbsent(kind, ignored -> new HashMap<>());
        long packed = pack(chunkX, chunkZ);
        Integer existing = grid.get(packed);
        if (existing != null) {
            return find(existing);
        }

        int nodeId = parent.size();
        parent.add(nodeId);
        rank.add(0);
        canonicalAnchor.add(new ChunkCoord(chunkX, chunkZ));
        grid.put(packed, nodeId);

        for (int dx = -neighborRadius; dx <= neighborRadius; dx++) {
            for (int dz = -neighborRadius; dz <= neighborRadius; dz++) {
                if (dx == 0 && dz == 0) continue;
                Integer nb = grid.get(pack(chunkX + dx, chunkZ + dz));
                if (nb != null) {
                    union(nodeId, nb);
                }
            }
        }
        return find(nodeId);
    }

    public Map<ChunkCoord, List<ChunkCoord>> canonicalClusters(String kind) {
        Map<Long, Integer> grid = kindGrids.get(kind);
        if (grid == null || grid.isEmpty()) {
            return Map.of();
        }
        Map<Integer, List<ChunkCoord>> groups = new HashMap<>();
        for (Map.Entry<Long, Integer> kv : grid.entrySet()) {
            int root = find(kv.getValue());
            int cx = (int) (kv.getKey() >> 32);
            int cz = kv.getKey().intValue();
            groups.computeIfAbsent(root, ignored -> new ArrayList<>()).add(new ChunkCoord(cx, cz));
        }
        List<Map.Entry<Integer, List<ChunkCoord>>> ordered = groups.entrySet().stream()
                .sorted(Comparator.comparing(e -> canonicalAnchor.get(e.getKey())))
                .toList();
        Map<ChunkCoord, List<ChunkCoord>> result = new LinkedHashMap<>();
        for (Map.Entry<Integer, List<ChunkCoord>> e : ordered) {
            List<ChunkCoord> sortedMembers = e.getValue().stream().sorted().toList();
            result.put(canonicalAnchor.get(e.getKey()), sortedMembers);
        }
        return Map.copyOf(result);
    }

    private int find(int x) {
        int cur = x;
        while (parent.get(cur) != cur) {
            int grand = parent.get(parent.get(cur));
            parent.set(cur, grand);
            cur = grand;
        }
        return cur;
    }

    private int union(int a, int b) {
        int ra = find(a);
        int rb = find(b);
        if (ra == rb) return ra;
        if (rank.get(ra) < rank.get(rb)) {
            int tmp = ra;
            ra = rb;
            rb = tmp;
        }
        parent.set(rb, ra);
        if (rank.get(ra).equals(rank.get(rb))) {
            rank.set(ra, rank.get(ra) + 1);
        }
        if (canonicalAnchor.get(rb).compareTo(canonicalAnchor.get(ra)) < 0) {
            canonicalAnchor.set(ra, canonicalAnchor.get(rb));
        }
        return ra;
    }

    private static long pack(int x, int z) {
        return (((long) x) << 32) | (z & 0xFFFF_FFFFL);
    }
}
