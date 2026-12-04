package dev.edgebands;

import java.util.List;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.shapes.VoxelShape;

final class Surface {
    static final Direction[] DIRECTIONS = Direction.values();
    static final Surface EMPTY = new Surface();
    final Face[] cells = new Face[6 * 3 * 4];
    int planes;
    int uniformPlanes;
    GrassBlend.Swatch[][] grassColors;

    record Face(Identifier texture, Direction cull, boolean shade, BakedQuad quad, int tintIndex) {}

    static int occupancy(VoxelShape shape) {
        int mask = 0;
        for (var box : shape.toAabbs()) {
            for (int cell = 0; cell < 8; cell++) {
                if (box.contains(0.25 + 0.5 * (cell & 1),
                        0.25 + 0.5 * ((cell >> 1) & 1), 0.25 + 0.5 * (cell >> 2))) {
                    mask |= 1 << cell;
                }
            }
        }
        return mask;
    }

    static Surface from(List<BlockStateModelPart> parts, int solid, GrassBlend grassBlend) {
        var surface = new Surface();
        for (var part : parts) {
            for (var cull : DIRECTIONS) {
                for (var quad : part.getQuads(cull)) surface.add(quad, cull, solid);
            }
            for (var quad : part.getQuads(null)) surface.add(quad, null, solid);
        }
        if (solid == 255) {
            for (var direction : DIRECTIONS) {
                int plane = direction.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 2 : 0;
                for (int cell = 0; cell < 4; cell++) {
                    if (surface.cells[planeIndex(direction, plane) * 4 + cell] == null) return EMPTY;
                }
            }
        }
        if (grassBlend != null) surface.grassColors = grassBlend.bake(parts);
        for (int p = surface.planes; p != 0; p &= p - 1) {
            int idx = Integer.numberOfTrailingZeros(p);
            int base = idx * 4;
            Face f = surface.cells[base];
            if (f != null && f == surface.cells[base + 1] && f == surface.cells[base + 2] && f == surface.cells[base + 3]) {
                surface.uniformPlanes |= 1 << idx;
            }
        }
        return surface;
    }

    private void add(BakedQuad quad, Direction cull, int solid) {
        var normal = quad.direction();
        int axis = normal.getAxis().ordinal();
        int uAxis = (axis + 1) % 3;
        int vAxis = (axis + 2) % 3;
        int sign = normal.getAxisDirection().getStep();
        float normalPos = quad.position(0).get(axis);
        int plane = Math.round(2 * normalPos);
        if (plane < 0 || plane > 2 || Math.abs(normalPos - plane * 0.5f) > 0.0001f) return;

        float minU = 1, minV = 1, maxU = 0, maxV = 0;
        int corners = 0;
        for (int vertex = 0; vertex < 4; vertex++) {
            var point = quad.position(vertex);
            if (Math.abs(point.get(axis) - normalPos) > 0.0001f) return;
            minU = Math.min(minU, point.get(uAxis));
            minV = Math.min(minV, point.get(vAxis));
            maxU = Math.max(maxU, point.get(uAxis));
            maxV = Math.max(maxV, point.get(vAxis));
        }
        for (int vertex = 0; vertex < 4; vertex++) {
            var point = quad.position(vertex);
            int u = end(point.get(uAxis), minU, maxU);
            int v = end(point.get(vAxis), minV, maxV);
            if (u < 0 || v < 0) return;
            corners |= 1 << (u + 2 * v);
        }
        if (corners != 15) return;

        var material = quad.materialInfo();
        var texture = material.sprite().contents().name();
        if (texture.getPath().equals("missingno")) return;
        var family = materialFamily(texture);
        var face = new Face(family, cull, material.shade(), quad, material.tintIndex());
        int planeIndex = planeIndex(normal, plane);
        for (int v = 0; v < 2; v++) {
            for (int u = 0; u < 2; u++) {
                if (minU > u * 0.5f + 0.0001f || maxU < (u + 1) * 0.5f - 0.0001f
                        || minV > v * 0.5f + 0.0001f || maxV < (v + 1) * 0.5f - 0.0001f) continue;
                int inside = sign > 0 ? plane - 1 : plane;
                if (!occupied(solid, axis, inside, u, v) || occupied(solid, axis, inside + sign, u, v)) continue;
                int index = planeIndex * 4 + v * 2 + u;
                if (cells[index] == null) cells[index] = face;
                planes |= 1 << planeIndex;
            }
        }
    }

    private static int end(float point, float low, float high) {
        if (Math.abs(point - low) < 0.0001f) return 0;
        return Math.abs(point - high) < 0.0001f ? 1 : -1;
    }

    private static boolean occupied(int mask, int axis, int depth, int u, int v) {
        if (depth < 0 || depth > 1) return false;
        int bit = depth << axis | u << ((axis + 1) % 3) | v << ((axis + 2) % 3);
        return (mask & (1 << bit)) != 0;
    }

    static int planeIndex(Direction direction, int plane) {
        return direction.ordinal() * 3 + plane;
    }

    static Identifier materialFamily(Identifier texture) {
        if (!texture.getNamespace().equals("minecraft")) return texture;
        String path = texture.getPath();
        int suffix = path.length();
        while (suffix > 0 && Character.isDigit(path.charAt(suffix - 1))) suffix--;
        if (suffix == path.length()) return texture;
        String base = path.substring(0, suffix);
        // Vanilla Tweaks uses e.g. stone2, deepslate3 and warped_planks2 as baked sprite IDs.
        if (base.startsWith("block/") && !base.endsWith("_") && !base.endsWith("_stage") && !base.endsWith("_contents")) {
            return texture.withPath(base);
        }
        return texture;
    }

}
