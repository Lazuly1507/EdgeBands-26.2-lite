package dev.edgebands;

import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.resources.model.geometry.BakedQuad;

final class MaterialSamples {
    private final ConcurrentHashMap<BakedQuad, Sample> samples = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<BakedQuad, Sample> leafSamples = new ConcurrentHashMap<>();
    private final GrassBlend textures;

    MaterialSamples(GrassBlend textures) {
        this.textures = textures;
    }

    Sample get(BakedQuad quad) {
        return samples.computeIfAbsent(quad, model -> bake(model, false));
    }

    Sample getLeaf(BakedQuad quad) {
        return leafSamples.computeIfAbsent(quad, model -> bake(model, true));
    }

    private Sample bake(BakedQuad quad, boolean keepLeafTexels) {
        var sprite = quad.materialInfo().sprite();
        var id = sprite.contents().name();
        if (sprite.isAnimated()) {
            // Use one stable accent from the sprite sheet, independent of the frame at mesh time.
            int accent = textures.animatedAccent(id);
            return accent < 0 ? Sample.EMPTY : new Sample(null, accent, 0, 0, 1, 1, null);
        }
        var image = textures.image(id);
        if (image == null) return Sample.EMPTY;
        int axis = quad.direction().getAxis().ordinal();
        int uAxis = (axis + 1) % 3, vAxis = (axis + 2) % 3;
        int low = 0, high = 0;
        for (int i = 1; i < 4; i++) {
            var point = quad.position(i);
            if (point.get(uAxis) + point.get(vAxis) < quad.position(low).get(uAxis) + quad.position(low).get(vAxis)) low = i;
            if (point.get(uAxis) + point.get(vAxis) > quad.position(high).get(uAxis) + quad.position(high).get(vAxis)) high = i;
        }
        int alongU = low, alongV = low;
        for (int i = 0; i < 4; i++) {
            if (i == low || i == high) continue;
            if (quad.position(i).get(uAxis) > quad.position(low).get(uAxis)) alongU = i;
            else alongV = i;
        }
        var origin = quad.position(low);
        float x0 = origin.get(uAxis), y0 = origin.get(vAxis);
        float width = quad.position(high).get(uAxis) - x0, height = quad.position(high).get(vAxis) - y0;
        float[] u = new float[3], v = new float[3];
        int[] vertices = {low, alongU, alongV};
        for (int i = 0; i < vertices.length; i++) {
            long uv = quad.packedUV(vertices[i]);
            u[i] = (UVPair.unpackU(uv) - sprite.getU0()) / (sprite.getU1() - sprite.getU0());
            v[i] = (UVPair.unpackV(uv) - sprite.getV0()) / (sprite.getV1() - sprite.getV0());
        }

        int[] pixels = new int[16 * 16], local = new int[16];
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                float s = (x + .5f) / 16, t = (y + .5f) / 16;
                pixels[x + y * 16] = image.sample(u[0] + (u[1] - u[0]) * s + (u[2] - u[0]) * t,
                        v[0] + (v[1] - v[0]) * s + (v[2] - v[0]) * t);
            }
        }
        int accent = AccentColor.pick(pixels);
        int[] region = new int[16];
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                for (int row = 0; row < 4; row++) {
                    System.arraycopy(pixels, x * 4 + (y * 4 + row) * 16, region, row * 4, 4);
                }
                int color = AccentColor.pick(region);
                local[x + 4 * y] = color < 0 ? accent : color;
            }
        }
        int[] texels = keepLeafTexels && x0 == 0 && y0 == 0 && width == 1 && height == 1 ? pixels : null;
        return new Sample(local, accent, x0, y0, width, height, texels);
    }

    record Sample(int[] colors, int accent, float x0, float y0, float width, float height, int[] texels) {
        static final Sample EMPTY = new Sample(null, -1, 0, 0, 1, 1, null);

        int texelAt(int x, int y) {
            int pixel = texels[x / 4 + 16 * (y / 4)];
            return pixel >>> 24 >= 128 ? pixel : 0;
        }

        int color(int x, int y, int tint, int selected, boolean outer, int strength) {
            if (accent < 0) return selected;
            if (colors == null) {
                return GrassBlend.blend(selected, GrassBlend.rimColor(0, accent, tint, selected, outer), strength);
            }
            float s = Math.clamp((x / 64f - x0) / width * 4 - .5f, 0, 3);
            float t = Math.clamp((y / 64f - y0) / height * 4 - .5f, 0, 3);
            int i = (int) s, j = (int) t, next = Math.min(i + 1, 3), below = Math.min(j + 1, 3);
            int top = GrassBlend.mix(colors[i + 4 * j], colors[next + 4 * j], Math.round((s - i) * 255));
            int bottom = GrassBlend.mix(colors[i + 4 * below], colors[next + 4 * below], Math.round((s - i) * 255));
            int local = GrassBlend.mix(top, bottom, Math.round((t - j) * 255));
            int rgb = GrassBlend.mix(local, accent, 112);
            int lifted = GrassBlend.rimColor(0, rgb, tint, selected, outer);
            return GrassBlend.blend(selected, lifted, strength);
        }
    }
}
