package com.mapbot;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public class MenuScreen extends Screen {
    public MenuScreen() { super(Component.literal("MapArt Bot")); }

    private void button(int row, String text, Runnable action) {
        addRenderableWidget(Button.builder(Component.literal(text), b -> action.run())
                .bounds(width / 2 - 110, 45 + row * 24, 220, 20).build());
    }

    @Override
    protected void init() {
        button(0, MapBot.bot.running ? "Остановить бота" : "Запустить бота", () -> {
            if (MapBot.bot.running) MapBot.bot.stop(minecraft);
            else MapBot.bot.start();
            onClose();
        });
        button(1, "Инструмент: " + MapBot.tool.getName().getString() + " (взять из руки)", () -> {
            var stack = minecraft.player.getMainHandItem();
            if (!stack.isEmpty()) MapBot.tool = stack.getItem();
            rebuildWidgets();
        });
        button(2, "Задержка установки: " + MapBot.delay + " тиков", () -> {
            MapBot.delay = MapBot.delay >= 10 ? 2 : MapBot.delay + 1;
            rebuildWidgets();
        });
        button(3, "Очистить выделение (" + MapBot.containers.size() + ")", () -> {
            MapBot.containers.clear();
            rebuildWidgets();
        });
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        super.render(g, mouseX, mouseY, delta);
        g.drawCenteredString(font, title, width / 2, 25, 0xFFFFFFFF);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
