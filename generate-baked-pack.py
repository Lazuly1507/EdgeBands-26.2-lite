import argparse
import glob
import io
import os
import zipfile
from PIL import Image

# Standard OptiFine/Continuity 47-tile CTM layout
TILES = {
    0:  (1, 1, 1, 1, 0, 0, 0, 0),
    1:  (1, 0, 1, 1, 0, 0, 0, 0),
    2:  (1, 0, 1, 0, 0, 0, 0, 0),
    3:  (1, 1, 1, 0, 0, 0, 0, 0),
    4:  (1, 0, 0, 1, 0, 0, 1, 0),
    5:  (1, 1, 0, 0, 0, 0, 0, 1),
    6:  (0, 0, 0, 1, 0, 1, 1, 0),
    7:  (1, 0, 0, 0, 0, 0, 1, 1),
    8:  (0, 0, 0, 0, 1, 0, 1, 1),
    9:  (0, 0, 0, 0, 1, 1, 0, 1),
    10: (0, 0, 0, 0, 0, 1, 1, 0),
    11: (0, 0, 0, 0, 0, 0, 1, 1),
    12: (1, 1, 0, 1, 0, 0, 0, 0),
    13: (1, 0, 0, 1, 0, 0, 0, 0),
    14: (1, 0, 0, 0, 0, 0, 0, 0),
    15: (1, 1, 0, 0, 0, 0, 0, 0),
    16: (0, 0, 1, 1, 0, 1, 0, 0),
    17: (0, 1, 1, 0, 1, 0, 0, 0),
    18: (0, 0, 1, 0, 1, 1, 0, 0),
    19: (0, 1, 0, 0, 1, 0, 0, 1),
    20: (0, 0, 0, 0, 0, 1, 1, 1),
    21: (0, 0, 0, 0, 1, 1, 1, 0),
    22: (0, 0, 0, 0, 1, 1, 0, 0),
    23: (0, 0, 0, 0, 1, 0, 0, 1),
    24: (0, 1, 0, 1, 0, 0, 0, 0),
    25: (0, 0, 0, 1, 0, 0, 0, 0),
    26: (0, 0, 0, 0, 0, 0, 0, 0),
    27: (0, 1, 0, 0, 0, 0, 0, 0),
    28: (0, 0, 0, 1, 0, 1, 0, 0),
    29: (1, 0, 0, 0, 0, 0, 1, 0),
    30: (0, 0, 0, 1, 0, 0, 1, 0),
    31: (1, 0, 0, 0, 0, 0, 0, 1),
    32: (0, 0, 0, 0, 0, 0, 1, 0),
    33: (0, 0, 0, 0, 0, 0, 0, 1),
    34: (0, 0, 0, 0, 1, 0, 1, 0),
    35: (0, 0, 0, 0, 0, 1, 0, 1),
    36: (0, 1, 1, 1, 0, 0, 0, 0),
    37: (0, 0, 1, 1, 0, 0, 0, 0),
    38: (0, 0, 1, 0, 0, 0, 0, 0),
    39: (0, 1, 1, 0, 0, 0, 0, 0),
    40: (0, 0, 1, 0, 1, 0, 0, 0),
    41: (0, 1, 0, 0, 0, 0, 0, 1),
    42: (0, 0, 1, 0, 0, 1, 0, 0),
    43: (0, 1, 0, 0, 1, 0, 0, 0),
    44: (0, 0, 0, 0, 0, 1, 0, 0),
    45: (0, 0, 0, 0, 1, 0, 0, 0),
    46: (0, 0, 0, 0, 1, 1, 1, 1),
}

def build_masks(size=32):
    masks = {}
    for tid, (top, right, bottom, left, ctl, ctr, cbr, cbl) in TILES.items():
        grid = bytearray(size * size)
        for y in range(size):
            for x in range(size):
                m = 0
                if (top and y == 0) or (bottom and y == size - 1) or (left and x == 0) or (right and x == size - 1):
                    m = 2
                elif (top and y == 1) or (bottom and y == size - 2) or (left and x == 1) or (right and x == size - 2):
                    m = 1
                if m < 2:
                    if (ctl and x == 0 and y == 0) or (ctr and x == size - 1 and y == 0) or \
                       (cbr and x == size - 1 and y == size - 1) or (cbl and x == 0 and y == size - 1):
                        m = 2
                    elif m < 1 and (
                        (ctl and x <= 1 and y <= 1) or (ctr and x >= size - 2 and y <= 1) or
                        (cbr and x >= size - 2 and y >= size - 2) or (cbl and x <= 1 and y >= size - 2)
                    ):
                        m = 1
                grid[y * size + x] = m
        masks[tid] = grid
    return masks

def pick_accent(img):
    """Pick the most distinctive color from a block texture.
    Strategy:
    1. Collect all visible pixels, compute overall average brightness.
    2. For each pixel, score = saturation^2 * alpha. This strongly favors
       the colorful pixels (ores, veins, patterns) over gray filler.
    3. If the block is very dark (avg brightness < 80), also boost weight
       for the brightest pixels to ensure the border stands out.
    4. Fallback: if no saturated pixels found, use brightness-weighted average.
    """
    pixels = [(r, g, b, a) for r, g, b, a in img.get_flattened_data() if a >= 16]
    if not pixels:
        return (255, 255, 255)

    # Pass 1: brightness-weighted average (fallback)
    br, bg, bb, bw = 0.0, 0.0, 0.0, 0.0
    total_brightness = 0.0
    for r, g, b, a in pixels:
        brightness = (r + g + b) / 3.0
        total_brightness += brightness
        w = (a / 255.0) * (0.5 + brightness / 255.0)
        br += r * w; bg += g * w; bb += b * w; bw += w
    avg_brightness = total_brightness / len(pixels)

    # Pass 2: saturation-weighted (pick colorful pixels)
    sr, sg, sb, sw = 0.0, 0.0, 0.0, 0.0
    for r, g, b, a in pixels:
        sat = max(r, g, b) - min(r, g, b)
        if sat < 12:
            continue
        w = sat * sat * (a / 255.0)
        # For dark blocks, also favor brighter pixels
        if avg_brightness < 80:
            brightness = max(r, g, b)
            w *= (1.0 + brightness / 128.0)
        sr += r * w; sg += g * w; sb += b * w; sw += w

    if sw > 0:
        accent = (int(sr / sw), int(sg / sw), int(sb / sw))
    elif bw > 0:
        accent = (int(br / bw), int(bg / bw), int(bb / bw))
    else:
        return (255, 255, 255)

    # For very dark blocks, apply a gentle floor so borders stay visible without washing out
    peak = max(accent)
    if peak < 60:
        accent = (min(255, accent[0] + 22), min(255, accent[1] + 22), min(255, accent[2] + 22))
    elif peak < 90 and avg_brightness < 80:
        boost = (90 - peak) / 90.0  # up to ~1.33x
        accent = (min(255, int(accent[0] * (1 + boost))),
                  min(255, int(accent[1] * (1 + boost))),
                  min(255, int(accent[2] * (1 + boost))))

    return accent

def edgebands_color(accent_rgb, outer, blend_pct=85):
    r, g, b = accent_rgb
    peak = max(r, g, b)
    lift = 1.65 if outer else 1.30
    if peak == 0:
        lifted = (0, 0, 0)
    else:
        gain = min(lift, 255.0 / peak)
        lifted = (min(255, round(r * gain)), min(255, round(g * gain)), min(255, round(b * gain)))
    t = blend_pct / 100.0
    return (
        round(255 * (1 - t) + lifted[0] * t),
        round(255 * (1 - t) + lifted[1] * t),
        round(255 * (1 - t) + lifted[2] * t),
    )

def make_rim_overlays(masks, accent_rgb, size=32, blend_pct=85):
    outer_rgba = (*edgebands_color(accent_rgb, True, blend_pct), round(0.65 * 255))
    inner_rgba = (*edgebands_color(accent_rgb, False, blend_pct), round(0.35 * 255))
    return _render_overlays(masks, outer_rgba, inner_rgba, size)

def make_ore_overlays(masks, tile, img, size=32):
    if tile in ("coal_ore", "deepslate_coal_ore"):
        outer_rgb, inner_rgb = (0, 0, 0), (0, 0, 0)
        outer_a, inner_a = round(0.75 * 255), round(0.40 * 255)
    elif "quartz" in tile:
        outer_rgb, inner_rgb = (248, 244, 238), (235, 228, 218)
        outer_a, inner_a = round(0.80 * 255), round(0.42 * 255)
    else:
        sr, sg, sb, sw = 0.0, 0.0, 0.0, 0.0
        is_iron = "iron" in tile
        for r, g, b, a in img.get_flattened_data():
            if a < 16:
                continue
            sat = max(r, g, b) - min(r, g, b)
            if is_iron:
                if (r - b) >= 18 and r >= 130:
                    w = (r - b)
                    sr += r * w; sg += g * w; sb += b * w; sw += w
            elif "nether" in tile:
                if g >= 110 and (r - b) >= 40:
                    w = g
                    sr += r * w; sg += g * w; sb += b * w; sw += w
            else:
                if sat >= 35:
                    w = sat * sat
                    sr += r * w; sg += g * w; sb += b * w; sw += w
        accent = (int(sr / sw), int(sg / sw), int(sb / sw)) if sw > 0 else pick_accent(img)
        outer_rgb = edgebands_color(accent, True, 92)
        inner_rgb = edgebands_color(accent, False, 92)
        outer_a, inner_a = round(0.85 * 255), round(0.45 * 255)
    return _render_overlays(masks, (*outer_rgb, outer_a), (*inner_rgb, inner_a), size)

def _render_overlays(masks, outer_rgba, inner_rgba, size):
    overlays = {}
    for tid, grid in masks.items():
        ov = Image.new("RGBA", (size, size), (0, 0, 0, 0))
        px = ov.load()
        for idx, m in enumerate(grid):
            if m == 2:
                px[idx % size, idx // size] = outer_rgba
            elif m == 1:
                px[idx % size, idx // size] = inner_rgba
        overlays[tid] = ov
    return overlays

def is_target_block_tex(name):
    if "leaves" in name or name in ("warped_stem", "crimson_stem", "stripped_warped_stem", "stripped_crimson_stem", "budding_amethyst"):
        return True
    skip_contains = (
        "door", "trapdoor", "rail", "sapling", "flower", "tulip", "orchid", "poppy", "dandelion",
        "fern", "seagrass", "kelp_plant", "vine", "ladder", "torch", "lantern", "campfire", "candle",
        "anvil", "bed", "banner", "sign", "cauldron", "hopper", "brewing", "beacon", "enchanting",
        "end_rod", "chain", "bars", "pane", "carpet", "button", "pressure_plate", "lever", "tripwire",
        "redstone_dust", "repeater", "comparator", "destroy_stage", "frosted_ice", "fire_", "lava", "water",
        "portal", "nether_portal", "end_portal", "grass_block_side_overlay", "overlay", "pot", "bamboo_stalk",
        "cactus", "sugar_cane", "wheat", "carrots", "potatoes", "beetroots", "cocoa", "stem", "coral_fan",
        "mushroom", "wart", "sprouts", "roots", "hanging", "dripstone", "amethyst_cluster", "bud", "sculk_vein",
        "short_grass", "tall_grass", "dry_grass", "bush", "cobweb", "lily_pad", "petals", "litter"
    )
    return not any(s in name for s in skip_contains)

def is_eligible(name, img):
    if "leaves" in name or "glass" in name or "ice" in name or name in ("slime_block", "honey_block"):
        return True
    data = list(img.get_flattened_data())
    opaque = sum(1 for r, g, b, a in data if a >= 200)
    return opaque / len(data) >= 0.85

def find_latest_mc_jar(mc_dir):
    import re
    candidates = glob.glob(os.path.join(mc_dir, "versions", "*", "*.jar"))
    valid = []
    for p in candidates:
        dirname = os.path.basename(os.path.dirname(p))
        if dirname + ".jar" != os.path.basename(p):
            continue
        # Skip modloader JARs (fabric-loader, neoforge, forge, optifine, etc.)
        if any(kw in dirname.lower() for kw in ("fabric", "forge", "optifine", "quilt", "liteloader")):
            continue
        # Must look like a vanilla version (e.g. "26.2", "1.21.5", "24w10a")
        if not re.match(r'^[\d]', dirname):
            continue
        try:
            with zipfile.ZipFile(p, "r") as z:
                if any(n.startswith("assets/minecraft/textures/block/") for n in z.namelist()):
                    valid.append(p)
        except Exception:
            pass
    if not valid:
        raise FileNotFoundError(f"Khong tim thay file JAR Minecraft vanilla trong {mc_dir}\\versions")
    return max(valid, key=os.path.getmtime)

def find_latest_vt(mc_dir):
    candidates = glob.glob(os.path.join(mc_dir, "resourcepacks", "VanillaTweaks*.zip"))
    return max(candidates, key=os.path.getmtime) if candidates else None

def main():
    default_mc = os.path.join(os.environ.get("APPDATA", ""), ".minecraft")
    parser = argparse.ArgumentParser(description="Tu dong tao EdgeBands-Baked-VT.zip cho Minecraft + Vanilla Tweaks")
    parser.add_argument("--mc", help="Duong dan file JAR Minecraft (mac dinh: tu tim ban moi nhat)")
    parser.add_argument("--vt", help="Duong dan file VanillaTweaks*.zip (tuy chon)")
    parser.add_argument("--out", default=os.path.join(default_mc, "resourcepacks", "EdgeBands-Baked-VT.zip"))
    args = parser.parse_args()

    mc_path = args.mc or find_latest_mc_jar(default_mc)
    vt_path = args.vt if args.vt is not None else find_latest_vt(default_mc)
    print(f"Minecraft JAR : {mc_path}")
    print(f"VanillaTweaks : {vt_path or '(khong co)'}")
    print(f"Output        : {args.out}")

    textures, mcmetas = {}, {}
    for src_path in ([mc_path, vt_path] if vt_path else [mc_path]):
        with zipfile.ZipFile(src_path, "r") as z:
            names = set(z.namelist())
            for n in names:
                if n.startswith("assets/minecraft/textures/block/") and n.endswith(".png"):
                    tile = n[len("assets/minecraft/textures/block/"):-4]
                    if is_target_block_tex(tile):
                        textures[tile] = z.read(n)
                        if n + ".mcmeta" in names:
                            mcmetas[tile] = z.read(n + ".mcmeta")
                        else:
                            mcmetas.pop(tile, None)

    masks_32 = build_masks(32)
    pack_mcmeta = '{"pack":{"description":"EdgeBands Baked CTM (0 Extra Quads, VT Compatible)","min_format":[88,0],"max_format":[120,0]}}'
    blocks_atlas = '{"sources":[{"type":"minecraft:directory","source":"ctm_rim","prefix":"ctm_rim/"}]}'
    count = 0

    with zipfile.ZipFile(args.out, "w", compression=zipfile.ZIP_DEFLATED) as oz:
        oz.writestr("pack.mcmeta", pack_mcmeta)
        oz.writestr("assets/minecraft/atlases/blocks.json", blocks_atlas)
        oz.writestr(
            "assets/minecraft/blockstates/grass_block.json",
            '{"variants":{"snowy=false":{"model":"minecraft:block/grass_block"},"snowy=true":{"model":"minecraft:block/grass_block_snow"}}}'
        )
        for tile, data in sorted(textures.items()):
            img = Image.open(io.BytesIO(data)).convert("RGBA")
            w, h = img.size
            if w not in (16, 32) or h % w != 0:
                continue
            frames = h // w
            if frames > 1 and tile not in mcmetas:
                continue
            if not is_eligible(tile, img):
                continue

            if w == 16:
                img = img.resize((32, 32 * frames), Image.Resampling.NEAREST)
            if tile.endswith("_ore") or tile == "ancient_debris":
                overlays = make_ore_overlays(masks_32, tile, img, 32)
            elif "amethyst" in tile:
                # Deep purple border for amethyst blocks
                overlays = _render_overlays(masks_32,
                    (90, 40, 160, round(0.80 * 255)),   # outer: deep purple
                    (130, 80, 200, round(0.42 * 255)),   # inner: medium purple
                    32)
            else:
                overlays = make_rim_overlays(masks_32, pick_accent(img), 32, blend_pct=85)

            mcmeta_bytes = mcmetas.get(tile)
            for tid, ov in overlays.items():
                if frames == 1:
                    out_img = Image.alpha_composite(img, ov)
                else:
                    out_img = img.copy()
                    for f in range(frames):
                        sub = Image.alpha_composite(img.crop((0, f * 32, 32, (f + 1) * 32)), ov)
                        out_img.paste(sub, (0, f * 32))
                buf = io.BytesIO()
                out_img.save(buf, format="PNG", optimize=False)
                oz.writestr(f"assets/minecraft/textures/ctm_rim/{tile}/{tid}.png", buf.getvalue())
                if mcmeta_bytes is not None:
                    oz.writestr(f"assets/minecraft/textures/ctm_rim/{tile}/{tid}.png.mcmeta", mcmeta_bytes)
            count += 1

    print(f"Xong! Da tao {args.out} voi {count} block textures.")

if __name__ == "__main__":
    main()
