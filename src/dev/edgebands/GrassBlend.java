package dev.edgebands;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;

final class GrassBlend {
    static final int SIDE_ROWS = 4;
    private final ResourceManager resources;
    private final ConcurrentHashMap<Identifier, Optional<Pixels>> pixels = new ConcurrentHashMap<>();


    private final ConcurrentHashMap<Identifier, Integer> spriteAccents = new ConcurrentHashMap<>();

    private final ConcurrentHashMap<Identifier, Integer> animatedAccents = new ConcurrentHashMap<>();

    int animatedAccent(Identifier sprite) {
        return animatedAccents.computeIfAbsent(sprite, id -> {
            var texture = image(id);
            return texture == null ? -1 : AccentColor.pickAnimated(texture.colors());
        });
    }

    int spriteAccent(Identifier sprite) {
        return spriteAccents.computeIfAbsent(sprite, id -> {
            var texture = image(id);
            return texture == null ? -1 : AccentColor.pick(texture.colors());
        });
    }

    GrassBlend(ResourceManager resources) {
        this.resources = resources;
    }

    Pixels image(Identifier sprite) {
        return pixels.computeIfAbsent(sprite, this::read).orElse(null);
    }

    static int blend(int selected, int sampled, int amount) {
        return selected & 0xff000000 | mix(selected, sampled, Math.round(amount * 255 / 100f));
    }

    record Swatch(int plain, int tinted) {
        int rimColor(int biome, int selected, boolean outer) {
            return GrassBlend.rimColor(plain, tinted, biome, selected, outer);
        }
    }

    static int rimColor(int plain, int tinted, int biome, int selected, boolean outer) {
        return rimColor(plain, tinted, biome, selected, outer ? 1.65f : 1.30f);
    }

    static int rimColor(int plain, int tinted, int biome, int selected, float lift) {
        int red = channel(plain, tinted, 16, biome), green = channel(plain, tinted, 8, biome),
                blue = channel(plain, tinted, 0, biome);
        int peak = Math.max(red, Math.max(green, blue));
        if (peak == 0) return selected & 0xff000000;
        // Lift all channels together and keep highlights within the RGB range.
        float gain = Math.min(lift, 255f / peak);
        return (Math.round(red * gain) * (selected >> 16 & 255) / 255) << 16
                | (Math.round(green * gain) * (selected >> 8 & 255) / 255) << 8
                | Math.round(blue * gain) * (selected & 255) / 255;
    }

    private static int channel(int plain, int tinted, int shift, int biome) {
        return (plain >> shift & 255) + (tinted >> shift & 255) * (biome >> shift & 255) / 255;
    }

    Swatch[][] bake(List<BlockStateModelPart> parts) {
        var result = new Swatch[6][];
        for (var face : Surface.DIRECTIONS) {
            var layers = new ArrayList<Layer>();
            for (var part : parts) {
                for (var quad : part.getQuads(face)) addLayer(layers, face, quad);
                for (var quad : part.getQuads(null)) addLayer(layers, face, quad);
            }
            if (layers.isEmpty()) continue;
            if (face.getAxis() == Direction.Axis.Y) continue;
            int rows = SIDE_ROWS;
            var swatches = new Swatch[rows];
            for (int row = 0; row < rows; row++) swatches[row] = average(layers, face.getAxis(), row, rows);
            result[face.ordinal()] = swatches;
        }
        return result;
    }

    private void addLayer(List<Layer> layers, Direction face, BakedQuad quad) {
        if (quad.direction() != face) return;
        var material = quad.materialInfo();
        var sprite = material.sprite();
        if (sprite.isAnimated()) return;
        var texture = image(sprite.contents().name());
        if (texture == null) return;
        int axis = face.getAxis().ordinal();
        int uAxis = (axis + 1) % 3, vAxis = (axis + 2) % 3;
        int origin = -1, alongU = -1, alongV = -1;
        for (int i = 0; i < 4; i++) {
            var point = quad.position(i);
            float u = point.get(uAxis), v = point.get(vAxis);
            if (Math.abs(point.get(axis) - (face.getAxisDirection().getStep() > 0 ? 1 : 0)) > 0.0001f
                    || Math.abs(u - Math.round(u)) > 0.0001f || Math.abs(v - Math.round(v)) > 0.0001f
                    || u < -0.0001f || v < -0.0001f || u > 1.0001f || v > 1.0001f) return;
            int corner = Math.round(u) + 2 * Math.round(v);
            if (corner == 0) origin = i;
            if (corner == 1) alongU = i;
            if (corner == 2) alongV = i;
        }
        if (origin < 0 || alongU < 0 || alongV < 0) return;
        long p0 = quad.packedUV(origin), pu = quad.packedUV(alongU), pv = quad.packedUV(alongV);
        float u0 = UVPair.unpackU(p0), v0 = UVPair.unpackV(p0);
        float uSpan = sprite.getU1() - sprite.getU0(), vSpan = sprite.getV1() - sprite.getV0();
        layers.add(new Layer(texture, material.tintIndex() == 0,
                (u0 - sprite.getU0()) / uSpan, (v0 - sprite.getV0()) / vSpan,
                (UVPair.unpackU(pu) - u0) / uSpan, (UVPair.unpackV(pu) - v0) / vSpan,
                (UVPair.unpackU(pv) - u0) / uSpan, (UVPair.unpackV(pv) - v0) / vSpan));
    }

    private static Swatch average(List<Layer> layers, Direction.Axis axis, int row, int rows) {
        int[] sums = new int[6];
        int samples = 0;
        for (int y = 0; y < 4; y++) {
            float height = (row + (y + 0.5f) / 4) / rows;
            for (int x = 0; x < 8; x++) {
                float across = (x + 0.5f) / 8;
                float u = axis == Direction.Axis.X ? height : across;
                float v = axis == Direction.Axis.X ? across : height;
                int plain = 0, tinted = 0, opacity = 0;
                for (var layer : layers) {
                    int color = layer.sample(u, v);
                    int a = color >>> 24;
                    plain = mix(plain, layer.tinted ? 0 : color, a);
                    tinted = mix(tinted, layer.tinted ? color : 0, a);
                    opacity = a + opacity * (255 - a) / 255;
                }
                if (opacity == 0) continue;
                samples++;
                for (int c = 0; c < 3; c++) {
                    sums[c] += plain >> (16 - 8 * c) & 255;
                    sums[c + 3] += tinted >> (16 - 8 * c) & 255;
                }
            }
        }
        if (samples == 0) return null;
        return new Swatch(sums[0] / samples << 16 | sums[1] / samples << 8 | sums[2] / samples,
                sums[3] / samples << 16 | sums[4] / samples << 8 | sums[5] / samples);
    }

    static int mix(int under, int over, int a) {
        int color = 0;
        for (int shift = 0; shift < 24; shift += 8) {
            int c = ((under >> shift & 255) * (255 - a) + (over >> shift & 255) * a) / 255;
            color |= c << shift;
        }
        return color;
    }

    private Optional<Pixels> read(Identifier sprite) {
        var resource = resources.getResource(sprite.withPrefix("textures/").withSuffix(".png"));
        if (resource.isEmpty()) return Optional.empty();
        try (var stream = resource.get().open(); var image = NativeImage.read(stream)) {
            return Optional.of(new Pixels(image.getWidth(), image.getHeight(), image.getPixels()));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    record Pixels(int width, int height, int[] colors) {
        int sample(float u, float v) {
            int x = Math.clamp((int) (u * width), 0, width - 1);
            int y = Math.clamp((int) (v * height), 0, height - 1);
            return colors[y * width + x];
        }
    }

    private record Layer(Pixels texture, boolean tinted, float u0, float v0,
                         float alongUU, float alongUV, float alongVU, float alongVV) {
        int sample(float u, float v) {
            return texture.sample(u0 + alongUU * u + alongVU * v, v0 + alongUV * u + alongVV * v);
        }
    }
}
