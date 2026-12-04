package dev.edgebands;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.MutableQuadView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.client.resources.model.sprite.MaterialBaker;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;

final class BakedCtm {
    private static final int[] TILE_LOOKUP = new int[256];

    // Exact 47-tile layout (top, right, bottom, left, ctl, ctr, cbr, cbl); 1 = draw border
    private static final int[][] TILES = {
        {1, 1, 1, 1, 0, 0, 0, 0}, // 0
        {1, 0, 1, 1, 0, 0, 0, 0}, // 1
        {1, 0, 1, 0, 0, 0, 0, 0}, // 2
        {1, 1, 1, 0, 0, 0, 0, 0}, // 3
        {1, 0, 0, 1, 0, 0, 1, 0}, // 4
        {1, 1, 0, 0, 0, 0, 0, 1}, // 5
        {0, 0, 0, 1, 0, 1, 1, 0}, // 6
        {1, 0, 0, 0, 0, 0, 1, 1}, // 7
        {0, 0, 0, 0, 1, 0, 1, 1}, // 8
        {0, 0, 0, 0, 1, 1, 0, 1}, // 9
        {0, 0, 0, 0, 0, 1, 1, 0}, // 10
        {0, 0, 0, 0, 0, 0, 1, 1}, // 11
        {1, 1, 0, 1, 0, 0, 0, 0}, // 12
        {1, 0, 0, 1, 0, 0, 0, 0}, // 13
        {1, 0, 0, 0, 0, 0, 0, 0}, // 14
        {1, 1, 0, 0, 0, 0, 0, 0}, // 15
        {0, 0, 1, 1, 0, 1, 0, 0}, // 16
        {0, 1, 1, 0, 1, 0, 0, 0}, // 17
        {0, 0, 1, 0, 1, 1, 0, 0}, // 18
        {0, 1, 0, 0, 1, 0, 0, 1}, // 19
        {0, 0, 0, 0, 0, 1, 1, 1}, // 20
        {0, 0, 0, 0, 1, 1, 1, 0}, // 21
        {0, 0, 0, 0, 1, 1, 0, 0}, // 22
        {0, 0, 0, 0, 1, 0, 0, 1}, // 23
        {0, 1, 0, 1, 0, 0, 0, 0}, // 24
        {0, 0, 0, 1, 0, 0, 0, 0}, // 25
        {0, 0, 0, 0, 0, 0, 0, 0}, // 26
        {0, 1, 0, 0, 0, 0, 0, 0}, // 27
        {0, 0, 0, 1, 0, 1, 0, 0}, // 28
        {1, 0, 0, 0, 0, 0, 1, 0}, // 29
        {0, 0, 0, 1, 0, 0, 1, 0}, // 30
        {1, 0, 0, 0, 0, 0, 0, 1}, // 31
        {0, 0, 0, 0, 0, 0, 1, 0}, // 32
        {0, 0, 0, 0, 0, 0, 0, 1}, // 33
        {0, 0, 0, 0, 1, 0, 1, 0}, // 34
        {0, 0, 0, 0, 0, 1, 0, 1}, // 35
        {0, 1, 1, 1, 0, 0, 0, 0}, // 36
        {0, 0, 1, 1, 0, 0, 0, 0}, // 37
        {0, 0, 1, 0, 0, 0, 0, 0}, // 38
        {0, 1, 1, 0, 0, 0, 0, 0}, // 39
        {0, 0, 1, 0, 1, 0, 0, 0}, // 40
        {0, 1, 0, 0, 0, 0, 0, 1}, // 41
        {0, 0, 1, 0, 0, 1, 0, 0}, // 42
        {0, 1, 0, 0, 1, 0, 0, 0}, // 43
        {0, 0, 0, 0, 0, 1, 0, 0}, // 44
        {0, 0, 0, 0, 1, 0, 0, 0}, // 45
        {0, 0, 0, 0, 1, 1, 1, 1}, // 46
    };

    static {
        for (int tid = 0; tid < TILES.length; tid++) {
            int[] t = TILES[tid];
            int mask = 0;
            for (int b = 0; b < 8; b++) {
                if (t[b] != 0) mask |= 1 << b;
            }
            TILE_LOOKUP[mask] = tid;
        }
    }

    static final class Entry {
        final TextureAtlasSprite orig;
        final TextureAtlasSprite[] tiles47;
        final Identifier family;

        Entry(TextureAtlasSprite orig, TextureAtlasSprite[] tiles47, Identifier family) {
            this.orig = orig;
            this.tiles47 = tiles47;
            this.family = family;
        }
    }

    static final class Table {
        private static final TextureAtlasSprite[] NONE = new TextureAtlasSprite[0];
        private final ResourceManager resources;
        private final ConcurrentHashMap<Identifier, TextureAtlasSprite[]> cache = new ConcurrentHashMap<>();

        Table(ResourceManager resources) {
            this.resources = resources;
        }

        Entry[] collect(BlockStateModel model, MaterialBaker materials) {
            List<BlockStateModelPart> parts = new ArrayList<>();
            model.collectParts(RandomSource.create(42L), parts);
            List<Entry> entries = new ArrayList<>();
            for (var part : parts) {
                for (var dir : Surface.DIRECTIONS) {
                    collectFromQuads(part.getQuads(dir), materials, entries);
                }
                collectFromQuads(part.getQuads(null), materials, entries);
            }
            return entries.isEmpty() ? null : entries.toArray(Entry[]::new);
        }

        private void collectFromQuads(List<net.minecraft.client.resources.model.geometry.BakedQuad> quads,
                                      MaterialBaker materials, List<Entry> entries) {
            for (var quad : quads) {
                var sprite = quad.materialInfo().sprite();
                boolean seen = false;
                for (var e : entries) {
                    if (e.orig == sprite) {
                        seen = true;
                        break;
                    }
                }
                if (seen) continue;
                var tiles = get47(sprite.contents().name(), materials);
                if (tiles != null) {
                    entries.add(new Entry(sprite, tiles, Surface.materialFamily(sprite.contents().name())));
                }
            }
        }

        private TextureAtlasSprite[] get47(Identifier origId, MaterialBaker materials) {
            var cached = cache.get(origId);
            if (cached != null) return cached == NONE ? null : cached;
            if (!origId.getNamespace().equals("minecraft") || !origId.getPath().startsWith("block/")) {
                cache.putIfAbsent(origId, NONE);
                return null;
            }
            String tile = origId.getPath().substring("block/".length());
            if (resources.getResource(Identifier.parse("minecraft:textures/ctm_rim/" + tile + "/0.png")).isEmpty()) {
                cache.putIfAbsent(origId, NONE);
                return null;
            }
            var arr = new TextureAtlasSprite[47];
            for (int i = 0; i < 47; i++) {
                var id = Identifier.parse("minecraft:ctm_rim/" + tile + "/" + i);
                arr[i] = materials.get(new Material(id, true), () -> "EdgeBands CTM").sprite();
            }
            cache.putIfAbsent(origId, arr);
            return arr;
        }
    }

    static boolean transformQuad(MutableQuadView quad, Entry[] entries, BlockAndTintGetter world,
                                 BlockPos pos, BlockState state, BlockPos.MutableBlockPos scratchPos) {
        var normal = quad.nominalFace();
        if (normal == null) return true;

        if (state.getBlock() instanceof LeavesBlock) {
            scratchPos.setWithOffset(pos, normal);
            if (world.getBlockState(scratchPos).getBlock() instanceof LeavesBlock) return true;
        }

        Entry match = findEntry(quad, entries);
        if (match == null) return true;

        // Determine +U (right) and +V (bottom) 3D directions from the quad's vertices & UVs
        float cx = 0, cy = 0, cz = 0, cu = 0, cv = 0;
        for (int i = 0; i < 4; i++) {
            cx += quad.x(i);
            cy += quad.y(i);
            cz += quad.z(i);
            cu += quad.u(i);
            cv += quad.v(i);
        }
        cx *= 0.25f; cy *= 0.25f; cz *= 0.25f; cu *= 0.25f; cv *= 0.25f;
        float ux = 0, uy = 0, uz = 0, vx = 0, vy = 0, vz = 0;
        for (int i = 0; i < 4; i++) {
            float dx = quad.x(i) - cx;
            float dy = quad.y(i) - cy;
            float dz = quad.z(i) - cz;
            float du = quad.u(i) - cu;
            float dv = quad.v(i) - cv;
            ux += dx * du; uy += dy * du; uz += dz * du;
            vx += dx * dv; vy += dy * dv; vz += dz * dv;
        }
        Direction dirRight = Direction.getApproximateNearest(ux, uy, uz);
        Direction dirLeft = dirRight.getOpposite();
        Direction dirBottom = Direction.getApproximateNearest(vx, vy, vz);
        Direction dirTop = dirBottom.getOpposite();

        boolean top = isBorder(world, pos, state, match.family, normal, dirTop, null, scratchPos);
        boolean right = isBorder(world, pos, state, match.family, normal, dirRight, null, scratchPos);
        boolean bottom = isBorder(world, pos, state, match.family, normal, dirBottom, null, scratchPos);
        boolean left = isBorder(world, pos, state, match.family, normal, dirLeft, null, scratchPos);

        boolean ctl = !top && !left && isBorder(world, pos, state, match.family, normal, dirTop, dirLeft, scratchPos);
        boolean ctr = !top && !right && isBorder(world, pos, state, match.family, normal, dirTop, dirRight, scratchPos);
        boolean cbr = !bottom && !right && isBorder(world, pos, state, match.family, normal, dirBottom, dirRight, scratchPos);
        boolean cbl = !bottom && !left && isBorder(world, pos, state, match.family, normal, dirBottom, dirLeft, scratchPos);

        int mask = (top ? 1 : 0) | (right ? 2 : 0) | (bottom ? 4 : 0) | (left ? 8 : 0)
                 | (ctl ? 16 : 0) | (ctr ? 32 : 0) | (cbr ? 64 : 0) | (cbl ? 128 : 0);
        TextureAtlasSprite target = match.tiles47[TILE_LOOKUP[mask]];

        TextureAtlasSprite orig = match.orig;
        float ou0 = orig.getU0(), du = orig.getU1() - ou0;
        float ov0 = orig.getV0(), dv = orig.getV1() - ov0;
        float tu0 = target.getU0(), tdu = target.getU1() - tu0;
        float tv0 = target.getV0(), tdv = target.getV1() - tv0;
        if (du != 0 && dv != 0) {
            for (int i = 0; i < 4; i++) {
                float nu = (quad.u(i) - ou0) / du;
                float nv = (quad.v(i) - ov0) / dv;
                quad.uv(i, tu0 + nu * tdu, tv0 + nv * tdv);
            }
        }
        return true;
    }

    static boolean hasShapedNeighbor(BlockAndTintGetter world, BlockPos pos, BlockPos.MutableBlockPos tmp) {
        for (var dir : Surface.DIRECTIONS) {
            tmp.setWithOffset(pos, dir);
            var b = world.getBlockState(tmp).getBlock();
            if (b instanceof SlabBlock || b instanceof StairBlock) return true;
        }
        return false;
    }

    static Identifier primaryFamily(BlockStateModel model) {
        List<BlockStateModelPart> parts = new ArrayList<>();
        model.collectParts(RandomSource.create(42L), parts);
        for (var part : parts) {
            for (var dir : Surface.DIRECTIONS) {
                for (var q : part.getQuads(dir)) {
                    var name = q.materialInfo().sprite().contents().name();
                    if (!name.getPath().equals("missingno")) return Surface.materialFamily(name);
                }
            }
            for (var q : part.getQuads(null)) {
                var name = q.materialInfo().sprite().contents().name();
                if (!name.getPath().equals("missingno")) return Surface.materialFamily(name);
            }
        }
        return null;
    }

    private static boolean isBorder(BlockAndTintGetter world, BlockPos pos, BlockState state, Identifier myFamily,
                                    Direction normal, Direction d1, Direction d2, BlockPos.MutableBlockPos tmp) {
        // Concave corner check: perpendicular solid/flush face (or leaf for LeavesBlock) in front of this edge/corner
        tmp.setWithOffset(pos, d1);
        if (d2 != null) tmp.move(d2);
        tmp.move(normal);
        var front = world.getBlockState(tmp);
        var frontBlock = front.getBlock();
        if (front.isSolidRender()
                || ((frontBlock instanceof SlabBlock || frontBlock instanceof StairBlock)
                    && Block.isFaceFull(front.getShape(world, tmp), normal.getOpposite()))
                || (state.getBlock() instanceof LeavesBlock && frontBlock instanceof LeavesBlock)) {
            return true;
        }

        // Same-plane neighbor check (including flush slabs/stairs and materialFamily variants)
        tmp.setWithOffset(pos, d1);
        if (d2 != null) tmp.move(d2);
        var next = world.getBlockState(tmp);
        if (next.getBlock() == state.getBlock()) return false;
        if (Block.isFaceFull(next.getShape(world, tmp), normal)) {
            var nextModel = Minecraft.getInstance().getModelManager().getBlockStateModelSet().get(next);
            if (nextModel instanceof RimModel rim && myFamily.equals(rim.primaryFamily)) {
                return false;
            }
        }
        return true;
    }

    private static Entry findEntry(MutableQuadView quad, Entry[] entries) {
        float u = 0.25f * (quad.u(0) + quad.u(1) + quad.u(2) + quad.u(3));
        float v = 0.25f * (quad.v(0) + quad.v(1) + quad.v(2) + quad.v(3));
        for (var e : entries) {
            var s = e.orig;
            if (u >= s.getU0() && u <= s.getU1() && v >= s.getV0() && v <= s.getV1()) {
                return e;
            }
        }
        return null;
    }
}
