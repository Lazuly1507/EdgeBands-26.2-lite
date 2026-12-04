package dev.edgebands;

import java.util.concurrent.CompletableFuture;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelModifier;
import net.fabricmc.fabric.api.client.model.loading.v1.PreparableModelLoadingPlugin;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;

public final class EdgeBands implements ClientModInitializer {
    private static final Identifier WHITE = Identifier.parse("edgebands:block/white");
    private static final Identifier BLACK = Identifier.parse("edgebands:block/black");

    @Override
    public void onInitializeClient() {
        RimSettings.initialize();
        PreparableModelLoadingPlugin.<ResourceManager>register(
                (shared, executor) -> CompletableFuture.completedFuture(shared.resourceManager()),
                (resources, context) -> {
                    boolean hasEdgeRims = resources.getResource(WHITE.withPrefix("textures/").withSuffix(".png")).isPresent()
                            && resources.getResource(BLACK.withPrefix("textures/").withSuffix(".png")).isPresent();
                    boolean hasBakedCtm = resources.getResource(Identifier.parse("minecraft:textures/ctm_rim/stone/0.png")).isPresent();
                    if (!hasEdgeRims && !hasBakedCtm) return;
                    var grassBlend = hasEdgeRims ? new GrassBlend(resources) : null;
                    var samples = hasEdgeRims ? new MaterialSamples(grassBlend) : null;
                    var ctmTable = hasBakedCtm ? new BakedCtm.Table(resources) : null;
                    context.modifyBlockModelAfterBake().register(ModelModifier.WRAP_LAST_PHASE, (model, bake) -> {
                        var state = bake.state();
                        var id = state.getBlock().builtInRegistryHolder().key().identifier();
                        if (model == null || !id.getNamespace().equals("minecraft") || state.hasOffsetFunction()) {
                            return model;
                        }
                        boolean shaped = state.getBlock() instanceof SlabBlock || state.getBlock() instanceof StairBlock;
                        var shape = state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
                        if (!shaped && !Block.isShapeFullBlock(shape)) return model;
                        var materials = bake.baker().materials();
                        net.minecraft.client.renderer.texture.TextureAtlasSprite white = null;
                        if (hasEdgeRims) {
                            white = materials.get(new Material(WHITE, true), () -> "Edge Bands").sprite();
                            if (!white.contents().name().equals(WHITE)) {
                                white = null;
                            }
                        }
                        int occupancy = Surface.occupancy(shape);
                        BakedCtm.Entry[] ctmEntries = (ctmTable != null && occupancy == 255)
                                ? ctmTable.collect(model, materials) : null;
                        if (white == null && ctmEntries == null) return model;
                        var primaryFamily = ctmEntries != null ? ctmEntries[0].family : BakedCtm.primaryFamily(model);
                        return new RimModel(model, shaped, occupancy, white,
                                grassBlend, samples, state.getBlock() == Blocks.GRASS_BLOCK,
                                state.getBlock() instanceof LeavesBlock, ctmEntries, primaryFamily);
                    });
                });
    }
}
