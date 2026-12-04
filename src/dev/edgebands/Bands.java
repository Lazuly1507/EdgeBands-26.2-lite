package dev.edgebands;

import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;

final class Bands {
    private static final int[] GRID = {0, 2, 4, 28, 30, 32, 34, 36, 60, 62, 64};
    private static final int[] THIN_GRID = {0, 1, 2, 30, 31, 32, 33, 34, 62, 63, 64};
    private static final int SIZE = GRID.length - 1;
    private static final ConcurrentHashMap<Integer, Strip[]> CACHE = new ConcurrentHashMap<>();

    private static final ConcurrentHashMap<Integer, Strip[]> THIN_CACHE = new ConcurrentHashMap<>();

    record Strip(int x0, int y0, int x1, int y1, boolean strong) {}

    static Strip[] forEdges(int mask, int insideCorners, boolean thin) {
        int key = mask | insideCorners << 16;
        return thin ? THIN_CACHE.computeIfAbsent(key, edges -> build(edges, THIN_GRID))
                : CACHE.computeIfAbsent(key, edges -> build(edges, GRID));
    }

    private static Strip[] build(int mask, int[] grid) {
        // Each half-face contributes four possible edge segments. Resolve corners once,
        // giving the stronger band priority where two bands would otherwise overlap.
        var tones = new int[SIZE][SIZE];
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                int cell = x / 5 + 2 * (y / 5);
                int edges = mask >> (cell * 4) & 15;
                int xx = x % 5, yy = y % 5;
                if ((edges & 1) != 0 && xx == 0 || (edges & 2) != 0 && xx == 4
                        || (edges & 4) != 0 && yy == 0 || (edges & 8) != 0 && yy == 4) {
                    tones[y][x] = 2;
                } else if ((edges & 1) != 0 && xx == 1 || (edges & 2) != 0 && xx == 3
                        || (edges & 4) != 0 && yy == 1 || (edges & 8) != 0 && yy == 3) {
                    tones[y][x] = 1;
                } else if (xx != 2 && yy != 2) {
                    int corner = (xx > 2 ? 1 : 0) + (yy > 2 ? 2 : 0);
                    if ((mask & (1 << (16 + cell * 4 + corner))) != 0) {
                        // Join the two bands through the occupied quadrant of a concave corner.
                        tones[y][x] = (xx == 0 || xx == 4) && (yy == 0 || yy == 4) ? 2 : 1;
                    }
                }
            }
        }
        var strips = new ArrayList<Strip>();
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                int tone = tones[y][x];
                if (tone == 0) continue;
                int endX = x + 1, endY = y + 1;
                while (endX < SIZE && tones[y][endX] == tone) endX++;
                rows:
                while (endY < SIZE) {
                    for (int col = x; col < endX; col++) if (tones[endY][col] != tone) break rows;
                    endY++;
                }
                for (int row = y; row < endY; row++) {
                    for (int col = x; col < endX; col++) tones[row][col] = 0;
                }
                strips.add(new Strip(grid[x], grid[y], grid[endX], grid[endY], tone == 2));
            }
        }
        return strips.toArray(Strip[]::new);
    }
}
