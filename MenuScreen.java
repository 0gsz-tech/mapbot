package com.mapbot;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class MenuScreen extends Screen {
    public MenuScreen() { super(Component.literal("MapArt Bot")); }

    private void button(int row, String text, Runnable action) {
        addRenderableWidget(Button.builder(Component.literal(text), b -> action.run())
                .bounds(width / 2 - 110, 40 + row * 24, 220, 20).build());
    }

    @Override
    protected void init() {
        button(0, MapBot.bot.running ? "Остановить бота" : "Запустить бота", () -> {
            if (MapBot.bot.running) {
                MapBot.bot.stop(minecraft);
                MapBot.say("Стоп");
            } else MapBot.bot.start();
            onClose();
        });
        button(1, "Список блоков", () -> minecraft.setScreen(new Blocks()));
        button(2, "Инструмент: " + MapBot.tool.getName(new ItemStack(MapBot.tool)).getString() + " (взять из руки)", () -> {
            var stack = minecraft.player.getMainHandItem();
            if (!stack.isEmpty()) MapBot.tool = stack.getItem();
            rebuildWidgets();
        });
        button(3, "Пауза между установками: " + MapBot.delay + " тиков", () -> {
            MapBot.delay = MapBot.delay >= 8 ? 0 : MapBot.delay + 1;
            rebuildWidgets();
        });
        button(4, "Блоков за раз: " + MapBot.perStep, () -> {
            MapBot.perStep = MapBot.perStep % 9 + 1;
            rebuildWidgets();
        });
        button(6, "Идти за блоками, когда осталось: " + MapBot.refillAt, () -> {
            int[] values = {0, 16, 64, 128, 256, 512};
            int next = 0;
            for (int i = 0; i < values.length; i++)
                if (values[i] == MapBot.refillAt) next = (i + 1) % values.length;
            MapBot.refillAt = values[next];
            rebuildWidgets();
        });
        button(7, "Опоры и движение...", () -> minecraft.setScreen(new Scaffold()));
        button(5, "Убрать выделение", () -> {
            MapBot.pos1 = MapBot.pos2 = null;
            rebuildWidgets();
        });
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        super.render(g, mouseX, mouseY, delta);
        g.drawCenteredString(font, title, width / 2, 22, 0xFFFFFFFF);
    }

    @Override
    public boolean isPauseScreen() { return false; }

    // настройки временных опор
    static class Scaffold extends Screen {
        Scaffold() { super(Component.literal("Опоры и движение")); }

        private void button(int row, String text, Runnable action) {
            addRenderableWidget(Button.builder(Component.literal(text), b -> action.run())
                    .bounds(width / 2 - 120, 45 + row * 24, 240, 20).build());
        }

        @Override
        protected void init() {
            button(0, "Строить опоры для висящих блоков: " + (MapBot.scaffold ? "да" : "нет"), () -> {
                MapBot.scaffold = !MapBot.scaffold;
                rebuildWidgets();
            });
            button(1, "Блок для опор: " + MapBot.scaffoldItem.getName(new ItemStack(MapBot.scaffoldItem)).getString() + " (из руки)", () -> {
                var stack = minecraft.player.getMainHandItem();
                if (!stack.isEmpty()) MapBot.scaffoldItem = stack.getItem();
                rebuildWidgets();
            });
            button(2, "Убирать опоры в конце: " + (MapBot.removeScaffold ? "да" : "нет"), () -> {
                MapBot.removeScaffold = !MapBot.removeScaffold;
                rebuildWidgets();
            });
            button(3, "Полёт в креативе: " + (MapBot.fly ? "да" : "нет"), () -> {
                MapBot.fly = !MapBot.fly;
                rebuildWidgets();
            });
            button(4, "Красться у края: " + (MapBot.sneakEdge ? "да" : "нет"), () -> {
                MapBot.sneakEdge = !MapBot.sneakEdge;
                rebuildWidgets();
            });
            button(5, "Элитры, если пути нет: " + (MapBot.elytra ? "да" : "нет"), () -> {
                MapBot.elytra = !MapBot.elytra;
                rebuildWidgets();
            });
            button(6, "Назад", () -> minecraft.setScreen(new MenuScreen()));
        }

        @Override
        public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
            super.render(g, mouseX, mouseY, delta);
            g.drawCenteredString(font, title, width / 2, 22, 0xFFFFFFFF);
        }

        @Override
        public boolean isPauseScreen() { return false; }
    }

    // список блоков схемы: клик включает и выключает блок
    static class Blocks extends Screen {
        private final List<Map.Entry<Item, Integer>> items = new ArrayList<>();
        private int page;

        Blocks() { super(Component.literal("Какие блоки ставить")); }

        private int perPage() { return Math.max(1, (height - 90) / 22); }

        private void button(int x, int y, int w, String text, Runnable action) {
            addRenderableWidget(Button.builder(Component.literal(text), b -> action.run()).bounds(x, y, w, 20).build());
        }

        @Override
        protected void init() {
            items.clear();
            items.addAll(MapBot.bot.listBlocks(minecraft).entrySet());
            int pages = Math.max(1, (items.size() + perPage() - 1) / perPage());
            page = Math.min(page, pages - 1);
            for (int i = 0; i < perPage() && page * perPage() + i < items.size(); i++) {
                var entry = items.get(page * perPage() + i);
                Item item = entry.getKey();
                String mark = MapBot.disabled.contains(item) ? "[  ] " : "[✔] ";
                button(width / 2 - 100, 35 + i * 22, 220,
                        mark + item.getName(new ItemStack(item)).getString() + " x" + entry.getValue(), () -> {
                            if (!MapBot.disabled.remove(item)) MapBot.disabled.add(item);
                            rebuildWidgets();
                        });
            }
            int y = height - 50;
            button(width / 2 - 120, y, 116, "Включить все", () -> { MapBot.disabled.clear(); rebuildWidgets(); });
            button(width / 2 + 4, y, 116, "Выключить все", () -> {
                items.forEach(e -> MapBot.disabled.add(e.getKey()));
                rebuildWidgets();
            });
            button(width / 2 - 120, y + 24, 50, "<", () -> { page = Math.max(0, page - 1); rebuildWidgets(); });
            button(width / 2 - 66, y + 24, 132, "Назад", () -> minecraft.setScreen(new MenuScreen()));
            button(width / 2 + 70, y + 24, 50, ">", () -> { page++; rebuildWidgets(); });
        }

        @Override
        public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
            super.render(g, mouseX, mouseY, delta);
            g.drawCenteredString(font, title, width / 2, 18, 0xFFFFFFFF);
            if (items.isEmpty())
                g.drawCenteredString(font, "Рядом нет непоставленных блоков схемы", width / 2, 60, 0xFFFF5555);
            for (int i = 0; i < perPage() && page * perPage() + i < items.size(); i++)
                g.renderItem(new ItemStack(items.get(page * perPage() + i).getKey()), width / 2 - 122, 37 + i * 22);
        }

        @Override
        public boolean isPauseScreen() { return false; }
    }
}
