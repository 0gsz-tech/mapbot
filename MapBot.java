package com.mapbot;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import org.lwjgl.glfw.GLFW;

import java.util.LinkedHashSet;
import java.util.Set;

public class MapBot implements ClientModInitializer {
    public static Item tool = Items.ARROW;
    public static int delay = 4;
    public static final Set<BlockPos> containers = new LinkedHashSet<>();
    public static final Bot bot = new Bot();
    private static long lastClick;

    public static void say(String text) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.displayClientMessage(Component.literal("[MapBot] " + text), false);
    }

    @Override
    public void onInitializeClient() {
        KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("mapbot", "main"));
        KeyMapping menu = KeyBindingHelper.registerKeyBinding(
                new KeyMapping("key.mapbot.menu", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_N, category));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (menu.consumeClick()) mc.setScreen(new MenuScreen());
            bot.tick(mc);
        });

        // Левый клик стрелой по сундуку / бочке / шалкеру
        AttackBlockCallback.EVENT.register((player, level, hand, pos, side) -> {
            if (!level.isClientSide() || !player.getMainHandItem().is(tool)) return InteractionResult.PASS;
            var block = level.getBlockState(pos).getBlock();
            if (!(block instanceof ChestBlock || block instanceof BarrelBlock || block instanceof ShulkerBoxBlock))
                return InteractionResult.PASS;
            if (System.currentTimeMillis() - lastClick > 300) {
                BlockPos p = pos.immutable();
                if (containers.remove(p)) say("Убрал: " + p.toShortString());
                else { containers.add(p); say("Добавил: " + p.toShortString()); }
            }
            lastClick = System.currentTimeMillis();
            return InteractionResult.FAIL;
        });

        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> {
            bot.stop(mc);
            containers.clear();
        });
    }
}
