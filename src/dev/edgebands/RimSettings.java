package dev.edgebands;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.slf4j.LoggerFactory;

record RimSettings(Band core, Band inner, int surfaceBlend, boolean thinBands, LeafMode leafMode, boolean cutoutMode) {
    enum LeafMode {
        SIMPLE("Simple"),
        DETAILED("Detailed"),
        OFF("Off");

        final String label;
        LeafMode(String label) { this.label = label; }
        static LeafMode parse(String value) {
            for (var m : values()) if (m.name().equalsIgnoreCase(value)) return m;
            return SIMPLE;
        }
    }

    static final RimSettings DEFAULT = new RimSettings(new Band(0xffffff, 36), new Band(0xffffff, 16), 60, false, LeafMode.SIMPLE, false);
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("edgebands.properties");
    private static volatile RimSettings settings = DEFAULT;

    record Band(int rgb, int opacity) {
        int argb() {
            return Math.round(opacity * 255 / 100f) << 24 | rgb;
        }

        String hex() {
            return String.format(Locale.ROOT, "%06X", rgb);
        }
    }

    static RimSettings current() {
        return settings;
    }

    static void initialize() {
        if (Files.isRegularFile(FILE)) {
            var properties = new Properties();
            try (var reader = Files.newBufferedReader(FILE)) {
                properties.load(reader);
                settings = new RimSettings(read(properties, "outer", DEFAULT.core), read(properties, "inner", DEFAULT.inner),
                        Math.clamp(Integer.parseInt(properties.getProperty("surface.blend", "60")), 0, 100),
                        Boolean.parseBoolean(properties.getProperty("bands.thin", "false")),
                        LeafMode.parse(properties.getProperty("leaves.mode", "SIMPLE")),
                        Boolean.parseBoolean(properties.getProperty("bands.cutout", "false")));
            } catch (IOException | IllegalArgumentException e) {
                LoggerFactory.getLogger("EdgeBands").warn("Unable to read Edge Bands colors, using defaults", e);
            }
        }
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) -> dispatcher.register(
                literal("edgebands").executes(command -> show(command.getSource()))
                        .then(bandCommand("outer", true))
                        .then(bandCommand("inner", false))
                        .then(literal("gui").executes(command -> {
                            var game = Minecraft.getInstance();
                            game.schedule(() -> game.gui.setScreen(new RimSettingsScreen(null)));
                            return 1;
                        }))
                        .then(literal("reset").executes(command -> apply(command.getSource(), DEFAULT)))));
    }

    private static LiteralArgumentBuilder<FabricClientCommandSource> bandCommand(String name, boolean outer) {
        return literal(name).then(argument("rgb", StringArgumentType.word())
                .then(argument("opacity", IntegerArgumentType.integer(0, 100)).executes(command -> {
                    Band band;
                    try {
                        band = parseBand(StringArgumentType.getString(command, "rgb"),
                                IntegerArgumentType.getInteger(command, "opacity"));
                    } catch (IllegalArgumentException e) {
                        command.getSource().sendError(Component.literal("Use a six-digit RGB value such as FFFFFF."));
                        return 0;
                    }
                    return apply(command.getSource(), outer
                            ? new RimSettings(band, settings.inner, settings.surfaceBlend, settings.thinBands, settings.leafMode, settings.cutoutMode)
                            : new RimSettings(settings.core, band, settings.surfaceBlend, settings.thinBands, settings.leafMode, settings.cutoutMode));
                })));
    }

    private static int apply(FabricClientCommandSource source, RimSettings next) {
        try {
            save(next);
        } catch (IOException e) {
            source.sendError(Component.literal("Could not save Edge Bands settings. Check config/edgebands.properties."));
            return 0;
        }
        return show(source);
    }

    static void save(RimSettings next) throws IOException {
        Files.createDirectories(FILE.getParent());
        Files.writeString(FILE, "outer.color=" + next.core.hex() + "\nouter.opacity=" + next.core.opacity
                + "\ninner.color=" + next.inner.hex() + "\ninner.opacity=" + next.inner.opacity
                + "\nsurface.blend=" + next.surfaceBlend + "\nbands.thin=" + next.thinBands
                + "\nleaves.mode=" + next.leafMode.name() + "\nbands.cutout=" + next.cutoutMode + "\n");
        if (!next.equals(settings)) {
            settings = next;
            var game = Minecraft.getInstance();
            if (game.level != null) game.levelExtractor.allChanged();
        }
    }

    private static int show(FabricClientCommandSource source) {
        var current = settings;
        source.sendFeedback(Component.literal("Edge Bands | outer #" + current.core.hex() + " " + current.core.opacity
                + "% | inner #" + current.inner.hex() + " " + current.inner.opacity + "%"));
        return 1;
    }

    private static Band read(Properties properties, String name, Band fallback) {
        return parseBand(properties.getProperty(name + ".color", fallback.hex()),
                Integer.parseInt(properties.getProperty(name + ".opacity", Integer.toString(fallback.opacity))));
    }

    private static Band parseBand(String color, int opacity) {
        if (!color.matches("[0-9a-fA-F]{6}") || opacity < 0 || opacity > 100) {
            throw new IllegalArgumentException("Invalid RGB or opacity");
        }
        return new Band(Integer.parseInt(color, 16), opacity);
    }
}
