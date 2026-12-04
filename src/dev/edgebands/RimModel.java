package dev.edgebands;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadAtlas;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.api.client.renderer.v1.model.FabricBlockStateModel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;

final class RimModel implements BlockStateModel, FabricBlockStateModel {
    private static final ThreadLocal<Work> WORK = ThreadLocal.withInitial(Work::new);
    private static final int[] DELTA_U = {-1, 1, 0, 0};
    private static final int[] DELTA_V = {0, 0, -1, 1};
    private static final Direction[][] NEIGHBORS = new Direction[3][4];
    static {
        for (var direction : Surface.DIRECTIONS) {
            int index = direction.getAxisDirection().getStep() < 0 ? 0 : 1;
            int axis = direction.getAxis().ordinal();
            NEIGHBORS[(axis + 2) % 3][index] = direction;
            NEIGHBORS[(axis + 1) % 3][2 + index] = direction;
        }
    }

    private final BlockStateModel base;
    private final FabricBlockStateModel renderer;
    private final boolean shaped;
    private final int occupancy;
    private final TextureAtlasSprite white;
    private final GrassBlend grassBlend;
    private final MaterialSamples samples;
    private final boolean grass, leaves;
    private final BakedCtm.Entry[] ctmEntries;
    final net.minecraft.resources.Identifier primaryFamily;
    private final ConcurrentHashMap<List<BlockStateModelPart>, Surface> surfaces = new ConcurrentHashMap<>();

    RimModel(BlockStateModel base, boolean shaped, int occupancy, TextureAtlasSprite white, GrassBlend grassBlend, MaterialSamples samples, boolean grass, boolean leaves, BakedCtm.Entry[] ctmEntries, net.minecraft.resources.Identifier primaryFamily) {
        this.base = base;
        this.renderer = (FabricBlockStateModel) base;
        this.shaped = shaped;
        this.occupancy = occupancy;
        this.white = white;
        this.grassBlend = grassBlend;
        this.samples = samples;
        this.grass = grass;
        this.leaves = leaves;
        this.ctmEntries = ctmEntries;
        this.primaryFamily = primaryFamily;
    }

    private Surface surface(Work work, BlockState state, BlockPos position) {
        work.random.setSeed(state.getSeed(position));
        work.parts.clear();
        base.collectParts(work.random, work.parts);
        var cached = surfaces.get(work.parts);
        if (cached != null) return cached;
        return surfaces.computeIfAbsent(List.copyOf(work.parts), parts -> Surface.from(parts, occupancy, grass ? grassBlend : null));
    }

    @Override
    public void emitQuads(QuadEmitter emitter, BlockAndTintGetter world, BlockPos pos,
                          BlockState state, RandomSource random, Predicate<Direction> culled) {
        var work = WORK.get();
        boolean shapedNeighbor = false;
        if (ctmEntries != null && world != BlockAndTintGetter.EMPTY && pos != null && state != null) {
            shapedNeighbor = BakedCtm.hasShapedNeighbor(world, pos, work.neighborPos);
            if (white == null || !shapedNeighbor) {
                emitter.pushTransform(quad -> BakedCtm.transformQuad(quad, ctmEntries, world, pos, state, work.neighborPos));
                try {
                    renderer.emitQuads(emitter, world, pos, state, random, culled);
                } finally {
                    emitter.popTransform();
                }
                return;
            }
        }
        renderer.emitQuads(emitter, world, pos, state, random, culled);
        if (white == null || world == BlockAndTintGetter.EMPTY || pos == null || state == null) return;
        int hidden = 0;
        for (var direction : Surface.DIRECTIONS) {
            if (culled.test(direction)) hidden |= 1 << direction.ordinal();
        }
        if (occupancy == 255 && hidden == 63) return;

        var settings = RimSettings.current();
        if (leaves && settings.leafMode() == RimSettings.LeafMode.OFF) return;
        boolean cutout = settings.cutoutMode();
        boolean solidLeaves = leaves && !Minecraft.getInstance().options.cutoutLeaves().get();
        int blend = settings.surfaceBlend();
        // A little more foliage color keeps the lighter edge from turning chalky.
        int leafBlend = solidLeaves ? blend + Math.round(blend * (100 - blend) / 100f) : blend;
        int coreColor = settings.core().argb(), innerColor = settings.inner().argb();
        if ((coreColor >>> 24 | innerColor >>> 24) == 0) return;
        if (cutout) {
            if (coreColor >>> 24 > 0) coreColor |= 0xff000000;
            if (innerColor >>> 24 > 0) innerColor |= 0xff000000;
        }

        var surface = surface(work, state, pos);
        var grassColors = settings.surfaceBlend() != 0 ? surface.grassColors : null;
        int grassTint = 0xffffff;
        boolean haveTint = false;
        work.parts.clear();
        work.sampled = 0;
        Arrays.fill(work.foldOccupancy, -1);
        try {
            for (int planes = surface.planes; planes != 0; planes &= planes - 1) {
                int planeIndex = Integer.numberOfTrailingZeros(planes);
                var normal = Surface.DIRECTIONS[planeIndex / 3];
                if (leaves) {
                    work.neighborPos.setWithOffset(pos, normal);
                    if (world.getBlockState(work.neighborPos).getBlock() instanceof LeavesBlock) continue;
                }
                Arrays.fill(work.edges, 0);
                Arrays.fill(work.corners, 0);
                Surface.Face leafFace = null;
                boolean fullBlock = occupancy == 255;
                if (fullBlock && !shapedNeighbor && (surface.uniformPlanes & (1 << planeIndex)) != 0) {
                    var face = surface.cells[planeIndex * 4];
                    if (face.cull() != null && (hidden & (1 << face.cull().ordinal())) != 0) continue;
                    if (leaves) leafFace = face;
                    int group = face.shade() ? 1 : 0;
                    boolean e0 = !joins(work, world, pos, state, surface, planeIndex, face, -1, 0);
                    boolean e1 = !joins(work, world, pos, state, surface, planeIndex, face, 2, 0);
                    boolean e2 = !joins(work, world, pos, state, surface, planeIndex, face, 0, -1);
                    boolean e3 = !joins(work, world, pos, state, surface, planeIndex, face, 0, 2);
                    int edgeMask = 0;
                    if (e0) edgeMask |= 1 | (1 << 8);
                    if (e1) edgeMask |= (1 << 5) | (1 << 13);
                    if (e2) edgeMask |= (1 << 2) | (1 << 6);
                    if (e3) edgeMask |= (1 << 11) | (1 << 15);
                    work.edges[group] = edgeMask;
                    int cornerMask = 0;
                    if (!e0 && !e2 && !joins(work, world, pos, state, surface, planeIndex, face, -1, -1)) cornerMask |= 1;
                    if (!e1 && !e2 && !joins(work, world, pos, state, surface, planeIndex, face, 2, -1)) cornerMask |= 1 << 5;
                    if (!e0 && !e3 && !joins(work, world, pos, state, surface, planeIndex, face, -1, 2)) cornerMask |= 1 << 10;
                    if (!e1 && !e3 && !joins(work, world, pos, state, surface, planeIndex, face, 2, 2)) cornerMask |= 1 << 15;
                    work.corners[group] = cornerMask;
                } else {
                    for (int cell = 0; cell < 4; cell++) {
                        var face = surface.cells[planeIndex * 4 + cell];
                        if (face == null || face.cull() != null && (hidden & (1 << face.cull().ordinal())) != 0) continue;
                        if (leaves) leafFace = face;
                        int u = cell % 2, v = cell / 2;
                        int open = 0;
                        for (int edge = 0; edge < 4; edge++) {
                            int nextU = u + DELTA_U[edge], nextV = v + DELTA_V[edge];
                            if (!joins(work, world, pos, state, surface, planeIndex, face, nextU, nextV)
                                    || (!fullBlock && insideFold(work, world, pos, normal, planeIndex % 3, u, v, nextU, nextV))) {
                                open |= 1 << edge;
                            }
                        }
                        int group = face.shade() ? 1 : 0;
                        work.edges[group] |= open << (cell * 4);
                        for (int corner = 0; corner < 4; corner++) {
                            int uEdge = corner & 1, vEdge = 2 + corner / 2;
                            if ((open & ((1 << uEdge) | (1 << vEdge))) != 0) continue;
                            if (!joins(work, world, pos, state, surface, planeIndex, face,
                                    u + DELTA_U[uEdge], v + DELTA_V[vEdge])) {
                                work.corners[group] |= 1 << (cell * 4 + corner);
                            }
                        }
                    }
                }
                if (work.edges[0] == 0 && work.edges[1] == 0 && work.corners[0] == 0 && work.corners[1] == 0) continue;
                int leafAccent = leafFace == null || settings.surfaceBlend() == 0 ? -1
                        : grassBlend.spriteAccent(leafFace.quad().materialInfo().sprite().contents().name());
                var leafMask = solidLeaves && leafFace != null && settings.leafMode() == RimSettings.LeafMode.DETAILED
                        ? samples.getLeaf(leafFace.quad()) : MaterialSamples.Sample.EMPTY;
                boolean tintedLeaf = leafAccent >= 0 && leafFace.tintIndex() >= 0;
                int leafTint = tintedLeaf ? tint(world, pos, state, leafFace) : 0xffffff;
                for (int group = 0; group < work.edges.length; group++) {
                    if (work.edges[group] == 0 && work.corners[group] == 0) continue;
                    float depth = (planeIndex % 3) * 0.5f + normal.getAxisDirection().getStep() * 0.0004f;
                    var rows = grassColors == null ? null : grassColors[normal.ordinal()];
                    if (rows != null && !haveTint) {
                        grassTint = Minecraft.getInstance().getBlockColors().getTintSource(state, 0).colorInWorld(state, world, pos);
                        haveTint = true;
                    }
                    for (var strip : Bands.forEdges(work.edges[group], work.corners[group], settings.thinBands())) {
                        int color = strip.strong() ? coreColor : innerColor;
                        if (color >>> 24 == 0) continue;
                        if (leaves) {
                            if (solidLeaves && !cutout) {
                                int alpha = Math.round((color >>> 24) * .80f);
                                color = alpha << 24 | color & 0xffffff;
                            }
                            int selected = color;
                            if (leafAccent >= 0) {
                                float lift = strip.strong() ? 1.85f : 1.43f;
                                if (solidLeaves) lift = strip.strong() ? 1.35f : 1.15f;
                                int sample = GrassBlend.rimColor(tintedLeaf ? 0 : leafAccent,
                                        tintedLeaf ? leafAccent : 0, leafTint, color, lift);
                                color = GrassBlend.blend(color, sample, leafBlend);
                            }
                            if (leafMask.texels() != null) {
                                emitTexturedLeaf(emitter, normal, depth, strip, selected, color, group != 0,
                                        leafMask, tintedLeaf, leafTint, leafBlend);
                            } else {
                                emit(emitter, normal, depth, strip.x0(), strip.y0(), strip.x1(), strip.y1(),
                                        strip.strong(), color, group != 0);
                            }
                        } else if (rows == null) {
                            emitMaterial(emitter, world, pos, state, surface, planeIndex, normal,
                                    depth, strip, color, group != 0, settings.surfaceBlend());
                        } else {
                            emitGrass(emitter, normal, depth, strip, rows, grassTint, color, group != 0, settings.surfaceBlend());
                        }
                    }
                }
            }
        } finally {
            work.parts.clear();
            Arrays.fill(work.neighbors, null);
        }
    }

    private boolean insideFold(Work work, BlockAndTintGetter world, BlockPos pos,
                               Direction normal, int plane, int u, int v, int nextU, int nextV) {
        int axis = normal.getAxis().ordinal();
        int outside = normal.getAxisDirection().getStep() > 0 ? plane : plane - 1;
        return solidAt(work, world, pos, axis, outside, nextU, nextV)
                && !solidAt(work, world, pos, axis, outside, u, v);
    }

    private boolean solidAt(Work work, BlockAndTintGetter world, BlockPos pos, int axis, int n, int u, int v) {
        int x = axis == 0 ? n : axis == 1 ? v : u;
        int y = axis == 0 ? u : axis == 1 ? n : v;
        int z = axis == 0 ? v : axis == 1 ? u : n;
        int dx = x >> 1, dy = y >> 1, dz = z >> 1;
        int solid = occupancy;
        if ((dx | dy | dz) != 0) {
            int slot = dx + 1 + 3 * (dy + 1) + 9 * (dz + 1);
            solid = work.foldOccupancy[slot];
            if (solid < 0) {
                work.neighborPos.set(pos.getX() + dx, pos.getY() + dy, pos.getZ() + dz);
                var neighbor = world.getBlockState(work.neighborPos);
                solid = 0;
                if (!neighbor.isAir()) {
                    var model = Minecraft.getInstance().getModelManager().getBlockStateModelSet().get(neighbor);
                    if (model instanceof RimModel rim) solid = rim.occupancy;
                }
                work.foldOccupancy[slot] = solid;
            }
        }
        int cell = (x & 1) + 2 * (y & 1) + 4 * (z & 1);
        return (solid & (1 << cell)) != 0;
    }

    private boolean joins(Work work, BlockAndTintGetter world, BlockPos pos, BlockState state,
                          Surface surface, int plane, Surface.Face face, int u, int v) {
        int index = plane * 4 + (u & 1) + 2 * (v & 1);
        boolean outsideU = u < 0 || u > 1, outsideV = v < 0 || v > 1;
        if (!outsideU && !outsideV) return surface.cells[index] != null;
        var normal = Surface.DIRECTIONS[plane / 3];
        int axis = normal.getAxis().ordinal();
        int uEdge = u < 0 ? 0 : 1, vEdge = v < 0 ? 2 : 3;
        Direction first = NEIGHBORS[axis][outsideU ? uEdge : vEdge];
        Direction second = outsideU && outsideV ? NEIGHBORS[axis][vEdge] : null;
        if (second == null && (plane % 3 == 0 || plane % 3 == 2)) {
            work.neighborPos.setWithOffset(pos, first).move(normal);
            if (world.getBlockState(work.neighborPos).isSolidRender()) return false;
        }
        int slot = second == null ? first.ordinal() : 6 + axis * 4 + uEdge + (vEdge - 2) * 2;
        sampleNeighbor(work, world, pos, state, slot, first, second);
        var nextFace = work.neighbors[slot].cells[index];
        return nextFace != null && (work.sameBlock[slot] || face.texture().equals(nextFace.texture()));
    }

    private void sampleNeighbor(Work work, BlockAndTintGetter world, BlockPos pos, BlockState state,
                                int slot, Direction side, Direction diagonal) {
        if ((work.sampled & (1 << slot)) != 0) return;
        work.sampled |= 1 << slot;
        work.neighborPos.setWithOffset(pos, side);
        if (diagonal != null) work.neighborPos.move(diagonal);
        var next = world.getBlockState(work.neighborPos);
        boolean same = state.getBlock() == next.getBlock();
        work.sameBlock[slot] = same;
        work.neighbors[slot] = Surface.EMPTY;
        if (next.isAir()) return;
        if (!same && !shaped && !(next.getBlock() instanceof SlabBlock)
                && !(next.getBlock() instanceof StairBlock)) return;
        var model = Minecraft.getInstance().getModelManager().getBlockStateModelSet().get(next);
        if (model instanceof RimModel rim) work.neighbors[slot] = rim.surface(work, next, work.neighborPos);
    }

    private void emitTexturedLeaf(QuadEmitter emitter, Direction normal, float depth, Bands.Strip strip,
                                  int selected, int fallback, boolean shade, MaterialSamples.Sample sample,
                                  boolean tinted, int tint, int blend) {
        // Sample along the narrow band. Merge neighboring texels of the same color.
        boolean alongX = strip.x1() - strip.x0() >= strip.y1() - strip.y0();
        int start = alongX ? strip.x0() : strip.y0();
        int end = alongX ? strip.x1() : strip.y1();
        int across = alongX ? (strip.y0() + strip.y1()) / 2 : (strip.x0() + strip.x1()) / 2;
        float lift = strip.strong() ? 1.70f : 1.35f;
        for (int runStart = start; runStart < end; ) {
            int texel = alongX ? sample.texelAt(runStart, across) : sample.texelAt(across, runStart);
            int runEnd = Math.min(end, (runStart / 4 + 1) * 4);
            while (runEnd < end && texel == (alongX ? sample.texelAt(runEnd, across) : sample.texelAt(across, runEnd))) {
                runEnd = Math.min(end, runEnd + 4);
            }
            int color;
            if (texel == 0) {
                int alpha = Math.round((fallback >>> 24) * .20f);
                color = alpha << 24 | fallback & 0xffffff;
            } else {
                int lifted = GrassBlend.rimColor(tinted ? 0 : texel, tinted ? texel : 0, tint, selected, lift);
                color = GrassBlend.blend(selected, lifted, blend);
            }
            if (color >>> 24 > 0) {
                emit(emitter, normal, depth, alongX ? runStart : strip.x0(), alongX ? strip.y0() : runStart,
                        alongX ? runEnd : strip.x1(), alongX ? strip.y1() : runEnd, strip.strong(), color, shade);
            }
            runStart = runEnd;
        }
    }

    private void emitMaterial(QuadEmitter emitter, BlockAndTintGetter world, BlockPos pos, BlockState state,
                              Surface surface, int plane, Direction normal, float depth, Bands.Strip strip,
                              int color, boolean shade, int blend) {
        int first = strip.x0() / 32 + 2 * (strip.y0() / 32);
        var face = surface.cells[plane * 4 + first];
        boolean same = true;
        for (int y = strip.y0() / 32; y <= (strip.y1() - 1) / 32; y++) {
            for (int x = strip.x0() / 32; x <= (strip.x1() - 1) / 32; x++) {
                same &= face == surface.cells[plane * 4 + x + 2 * y];
            }
        }
        if (same || blend == 0) {
            emitSample(emitter, normal, depth, strip, color, shade, blend,
                    face, world, pos, state);
            return;
        }
        for (int y = strip.y0() / 32; y <= (strip.y1() - 1) / 32; y++) {
            for (int x = strip.x0() / 32; x <= (strip.x1() - 1) / 32; x++) {
                var clipped = new Bands.Strip(Math.max(strip.x0(), x * 32), Math.max(strip.y0(), y * 32),
                        Math.min(strip.x1(), (x + 1) * 32), Math.min(strip.y1(), (y + 1) * 32), strip.strong());
                emitSample(emitter, normal, depth, clipped, color, shade, blend,
                        surface.cells[plane * 4 + x + 2 * y], world, pos, state);
            }
        }
    }

    private void emitSample(QuadEmitter emitter, Direction normal, float depth, Bands.Strip strip,
                            int color, boolean shade, int blend, Surface.Face face,
                            BlockAndTintGetter world, BlockPos pos, BlockState state) {
        var sample = blend == 0 || face == null ? MaterialSamples.Sample.EMPTY : samples.get(face.quad());
        int tint = sample == MaterialSamples.Sample.EMPTY ? 0xffffff : tint(world, pos, state, face);
        emit(emitter, normal, depth, strip.x0(), strip.y0(), strip.x1(), strip.y1(), strip.strong(),
                color, shade, sample, tint, blend);
    }

    private static int tint(BlockAndTintGetter world, BlockPos pos, BlockState state, Surface.Face face) {
        if (face.tintIndex() < 0) return 0xffffff;
        return Minecraft.getInstance().getBlockColors().getTintSource(state, face.tintIndex()).colorInWorld(state, world, pos);
    }

    private void emitGrass(QuadEmitter emitter, Direction normal, float depth, Bands.Strip strip,
                           GrassBlend.Swatch[] rows, int tint, int color, boolean shade, int strength) {
        if (rows.length == 1) {
            var row = rows[0];
            emit(emitter, normal, depth, strip.x0(), strip.y0(), strip.x1(), strip.y1(), strip.strong(),
                    row == null ? color : GrassBlend.blend(color, row.rimColor(tint, color, strip.strong()), strength), shade);
            return;
        }
        // On a vertical face, use the color of the band of grass or dirt that the edge passes through.
        boolean heightIsU = normal.getAxis() == Direction.Axis.X;
        int low = heightIsU ? strip.x0() : strip.y0();
        int high = heightIsU ? strip.x1() : strip.y1();
        int rowSize = 64 / rows.length;
        for (int start = low; start < high; ) {
            int row = start / rowSize;
            int end = Math.min(high, (row + 1) * rowSize);
            var swatch = rows[row];
            int tinted = swatch == null ? color : GrassBlend.blend(color, swatch.rimColor(tint, color, strip.strong()), strength);
            emit(emitter, normal, depth, heightIsU ? start : strip.x0(), heightIsU ? strip.y0() : start,
                    heightIsU ? end : strip.x1(), heightIsU ? strip.y1() : end, strip.strong(), tinted, shade);
            start = end;
        }
    }

    private void emit(QuadEmitter emitter, Direction normal, float depth, int x0, int y0, int x1, int y1,
                      boolean strong, int color, boolean shade) {
        emit(emitter, normal, depth, x0, y0, x1, y1, strong, color, shade,
                MaterialSamples.Sample.EMPTY, 0xffffff, 0);
    }

    private void emit(QuadEmitter emitter, Direction normal, float depth, int x0, int y0, int x1, int y1,
                      boolean strong, int color, boolean shade, MaterialSamples.Sample sample, int tint, int blend) {
        float u0 = x0 / 64f, u1 = x1 / 64f;
        float v0 = y0 / 64f, v1 = y1 / 64f;
        boolean positive = normal.getAxisDirection().getStep() > 0;
        int axis = normal.getAxis().ordinal();
        vertex(emitter, 0, axis, depth, u0, v0);
        vertex(emitter, 1, axis, depth, positive ? u1 : u0, positive ? v0 : v1);
        vertex(emitter, 2, axis, depth, u1, v1);
        vertex(emitter, 3, axis, depth, positive ? u0 : u1, positive ? v1 : v0);
        float u = white.getU(0.5f);
        float v = white.getV(strong ? 0.25f : 0.75f);
        if (sample == MaterialSamples.Sample.EMPTY || blend == 0) {
            for (int i = 0; i < 4; i++) emitter.uv(i, u, v).color(i, color);
        } else {
            emitter.uv(0, u, v).color(0, sample.color(x0, y0, tint, color, strong, blend));
            emitter.uv(1, u, v).color(1, sample.color(positive ? x1 : x0, positive ? y0 : y1, tint, color, strong, blend));
            emitter.uv(2, u, v).color(2, sample.color(x1, y1, tint, color, strong, blend));
            emitter.uv(3, u, v).color(3, sample.color(positive ? x0 : x1, positive ? y1 : y0, tint, color, strong, blend));
        }
        emitter.nominalFace(normal).atlas(QuadAtlas.BLOCK)
                .chunkLayer(RimSettings.current().cutoutMode() ? ChunkSectionLayer.CUTOUT : ChunkSectionLayer.TRANSLUCENT)
                .diffuseShade(shade).emit();
    }

    private static void vertex(QuadEmitter emitter, int index, int axis, float depth, float u, float v) {
        switch (axis) {
            case 0 -> emitter.pos(index, depth, u, v);
            case 1 -> emitter.pos(index, v, depth, u);
            case 2 -> emitter.pos(index, u, v, depth);
        }
    }

    @Override public void collectParts(RandomSource random, List<BlockStateModelPart> parts) {
        base.collectParts(random, parts);
    }
    @Override public Material.Baked particleMaterial() { return base.particleMaterial(); }
    @Override public int materialFlags() { return base.materialFlags(); }
    @Override public Object createGeometryKey(BlockAndTintGetter world, BlockPos pos,
                                               BlockState state, RandomSource random) {
        // The delegate's key cannot describe this model's neighbor-dependent geometry.
        return null;
    }
    @Override public Material.Baked particleMaterial(BlockAndTintGetter world, BlockPos pos, BlockState state) {
        return renderer.particleMaterial(world, pos, state);
    }
    @Override public int materialFlags(BlockAndTintGetter world, BlockPos pos, BlockState state, RandomSource random) {
        return renderer.materialFlags(world, pos, state, random);
    }

    private static final class Work {
        final RandomSource random = RandomSource.create(0);
        final ArrayList<BlockStateModelPart> parts = new ArrayList<>();
        final BlockPos.MutableBlockPos neighborPos = new BlockPos.MutableBlockPos();
        final Surface[] neighbors = new Surface[18]; // 6 face neighbors and 12 edge diagonals
        final boolean[] sameBlock = new boolean[18];
        final int[] edges = new int[2];
        final int[] corners = new int[2];
        final int[] foldOccupancy = new int[27];
        int sampled;
    }
}
