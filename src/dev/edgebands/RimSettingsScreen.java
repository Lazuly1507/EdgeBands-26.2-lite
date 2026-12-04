package dev.edgebands;

import java.io.IOException;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class RimSettingsScreen extends Screen {
    private static final int WHITE = 0xffffffff;
    private final Screen parent;
    private BandSliders outer, inner;
    private ValueSlider surfaceBlend;
    private CycleButton<Boolean> thinBands;
    private CycleButton<RimSettings.LeafMode> leafMode;
    private CycleButton<Boolean> cutoutMode;
    private int left, top, panelWidth;
    private boolean saveFailed;

    RimSettingsScreen(Screen parent) {
        super(Component.translatable("edgebands.settings.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        var settings = outer == null ? RimSettings.current() : draft();

        panelWidth = Math.min(324, width - 24);
        left = (width - panelWidth) / 2;
        top = Math.max(4, (height - 262) / 2);
        outer = bandSliders(top + 33, settings.core());
        inner = bandSliders(top + 76, settings.inner());
        surfaceBlend = addRenderableWidget(new ValueSlider(left, top + 104, panelWidth, "edgebands.settings.surface_blend", 100, settings.surfaceBlend()));
        int half = (panelWidth - 6) / 2;
        thinBands = addRenderableWidget(CycleButton.builder(thin -> Component.literal(thin ? "1/64" : "1/32"), settings.thinBands())
                .withValues(false, true).create(left, top + 128, half, 20, Component.translatable("edgebands.settings.band_width")));
        cutoutMode = addRenderableWidget(CycleButton.builder(cutout -> Component.literal(cutout ? "Cutout" : "Translucent"), settings.cutoutMode())
                .withValues(false, true).create(left + half + 6, top + 128, panelWidth - half - 6, 20, Component.translatable("edgebands.settings.render_layer")));
        leafMode = addRenderableWidget(CycleButton.<RimSettings.LeafMode>builder(mode -> Component.literal(mode.label), settings.leafMode())
                .withValues(RimSettings.LeafMode.values()).create(left, top + 150, panelWidth, 20, Component.translatable("edgebands.settings.leaf_mode")));

        int buttonWidth = (panelWidth - 12) / 3;
        addRenderableWidget(Button.builder(Component.translatable("edgebands.settings.defaults"), button -> resetFields())
                .bounds(left, top + 235, buttonWidth, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), button -> onClose())
                .bounds(left + buttonWidth + 6, top + 235, buttonWidth, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("edgebands.settings.apply"), button -> save())
                .bounds(left + 2 * (buttonWidth + 6), top + 235, buttonWidth, 20).build());
    }

    private BandSliders bandSliders(int y, RimSettings.Band band) {
        int size = (panelWidth - 18) / 4;
        int gap = size + 6;
        return new BandSliders(
                addRenderableWidget(new ValueSlider(left, y, size, "R", 255, band.rgb() >> 16 & 255)),
                addRenderableWidget(new ValueSlider(left + gap, y, size, "G", 255, band.rgb() >> 8 & 255)),
                addRenderableWidget(new ValueSlider(left + 2 * gap, y, size, "B", 255, band.rgb() & 255)),
                addRenderableWidget(new ValueSlider(left + 3 * gap, y, size, null, 100, band.opacity())));
    }

    private void resetFields() {
        var defaults = RimSettings.DEFAULT;
        outer.set(defaults.core());
        inner.set(defaults.inner());
        surfaceBlend.setAmount(defaults.surfaceBlend());
        thinBands.setValue(defaults.thinBands());
        leafMode.setValue(defaults.leafMode());
        cutoutMode.setValue(defaults.cutoutMode());
        saveFailed = false;
    }

    private RimSettings draft() {
        return new RimSettings(outer.band(), inner.band(), surfaceBlend.amount(), thinBands.getValue(), leafMode.getValue(), cutoutMode.getValue());
    }

    private void save() {
        try {
            RimSettings.save(draft());
            onClose();
        } catch (IOException e) {
            saveFailed = true;
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        var next = draft();
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        graphics.centeredText(font, title, width / 2, top, WHITE);
        bandLabel(graphics, "edgebands.settings.outer", next.core(), top + 21);
        bandLabel(graphics, "edgebands.settings.inner", next.inner(), top + 64);
        graphics.text(font, Component.translatable("edgebands.settings.preview"), left, top + 176, WHITE);
        int half = (panelWidth - 8) / 2;
        preview(graphics, left, top + 188, half, 0xff485050, next);
        preview(graphics, left + half + 8, top + 188, half, 0xffd0d4d5, next);
        if (saveFailed) {
            graphics.text(font, Component.translatable("edgebands.settings.save_failed"), left, top + 218, 0xffff8080);
        }
    }

    private void bandLabel(GuiGraphicsExtractor graphics, String key, RimSettings.Band band, int y) {
        graphics.text(font, Component.translatable(key), left, y, WHITE);
        String color = "#" + band.hex();
        graphics.text(font, color, left + panelWidth - font.width(color), y, 0xffd3d3d3);
    }

    private static void preview(GuiGraphicsExtractor graphics, int x, int y, int width, int surface, RimSettings next) {
        graphics.fill(x, y, x + width, y + 24, surface);
        int stroke = next.thinBands() ? 1 : 2;
        frame(graphics, x, y, width, 24, stroke, next.core().argb());
        frame(graphics, x + stroke, y + stroke, width - 2 * stroke, 24 - 2 * stroke, stroke, next.inner().argb());
    }

    private static void frame(GuiGraphicsExtractor graphics, int x, int y, int width, int height, int stroke, int color) {
        graphics.fill(x, y, x + width, y + stroke, color);
        graphics.fill(x, y + height - stroke, x + width, y + height, color);
        graphics.fill(x, y + stroke, x + stroke, y + height - stroke, color);
        graphics.fill(x + width - stroke, y + stroke, x + width, y + height - stroke, color);
    }

    @Override public void onClose() { minecraft.gui.setScreen(parent); }
    @Override public boolean isPauseScreen() { return false; }

    private record BandSliders(ValueSlider red, ValueSlider green, ValueSlider blue, ValueSlider opacity) {
        RimSettings.Band band() {
            return new RimSettings.Band(red.amount() << 16 | green.amount() << 8 | blue.amount(), opacity.amount());
        }

        void set(RimSettings.Band band) {
            red.setAmount(band.rgb() >> 16 & 255);
            green.setAmount(band.rgb() >> 8 & 255);
            blue.setAmount(band.rgb() & 255);
            opacity.setAmount(band.opacity());
        }
    }

    private static final class ValueSlider extends AbstractSliderButton {
        private final String channel;
        private final int max;

        ValueSlider(int x, int y, int width, String channel, int max, int amount) {
            super(x, y, width, 20, Component.empty(), amount / (double) max);
            this.channel = channel;
            this.max = max;
            updateMessage();
        }

        int amount() { return (int) Math.round(value * max); }
        void setAmount(int amount) { setValue(amount / (double) max); }
        @Override protected void updateMessage() {
            setMessage(channel == null ? Component.translatable("edgebands.settings.opacity", amount())
                    : channel.length() == 1 ? Component.literal(channel + " " + amount()) : Component.translatable(channel, amount()));
        }
        @Override protected void applyValue() {}
    }
}
