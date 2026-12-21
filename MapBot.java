package com.mapbot;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.InteractionHand;
import net.minecraft.ChatFormatting;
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

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class MapBot implements ClientModInitializer {
    public static Item tool = Items.ARROW;
    public static int delay = 0;
    public static int refillAt = 0;
    public static boolean fly = true, sneakEdge = true, elytra = true;
    public static boolean scaffold = true, removeScaffold = true;
    public static Item scaffoldItem = Items.COBBLESTONE;
    public static BlockPos pos1, pos2;
    public static int perStep = 9;
    public static final Set<Item> disabled = new HashSet<>();
    public static final Bot bot = new Bot();

    private static long lastSay;

    private static void overlay(String text) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.displayClientMessage(Component.literal(text).withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD), true);
    }

    public static void say(String text) {
        lastSay = System.currentTimeMillis();
        overlay(text);
    }

    // все сундуки, бочки и шалкеры внутри выделенной области
    public static List<BlockPos> containers() {
        List<BlockPos> list = new ArrayList<>();
        var level = Minecraft.getInstance().level;
        if (level == null || pos1 == null || pos2 == null) return list;
        long volume = (long) (Math.abs(pos1.getX() - pos2.getX()) + 1) * (Math.abs(pos1.getY() - pos2.getY()) + 1)
                * (Math.abs(pos1.getZ() - pos2.getZ()) + 1);
        if (volume > 200000) return list;
        for (BlockPos p : BlockPos.betweenClosed(pos1, pos2)) {
            var block = level.getBlockState(p).getBlock();
            if (block instanceof ChestBlock || block instanceof BarrelBlock || block instanceof ShulkerBoxBlock)
                list.add(p.immutable());
        }
        return list;
    }

    private static void report(String name) {
        say(name + " поставлена" + (pos1 != null && pos2 != null ? ", сундуков в области: " + containers().size() : ""));
    }

    @Override
    public void onInitializeClient() {
        KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("mapbot", "main"));
        KeyMapping menu = KeyBindingHelper.registerKeyBinding(
                new KeyMapping("key.mapbot.menu", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_N, category));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (menu.consumeClick()) mc.setScreen(new MenuScreen());
            bot.tick(mc);
            // постоянная надпись, пока бот работает
            if (bot.running && mc.level != null && mc.level.getGameTime() % 10 == 0
                    && System.currentTimeMillis() - lastSay > 2500)
                overlay("● Бот работает | осталось блоков: " + bot.remaining());
        });

        // Стрела: левый клик = точка 1, правый = точка 2
        AttackBlockCallback.EVENT.register((player, level, hand, pos, side) -> {
            if (!level.isClientSide() || bot.running || !player.getMainHandItem().is(tool)) return InteractionResult.PASS;
            if (!pos.equals(pos1)) { pos1 = pos.immutable(); report("Точка 1"); }
            return InteractionResult.FAIL;
        });
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (!level.isClientSide() || bot.running || hand != InteractionHand.MAIN_HAND
                    || !player.getMainHandItem().is(tool)) return InteractionResult.PASS;
            if (!hit.getBlockPos().equals(pos2)) { pos2 = hit.getBlockPos().immutable(); report("Точка 2"); }
            return InteractionResult.FAIL;
        });

        // рамка выделения из частиц
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (mc.level == null || mc.player == null || pos1 == null || pos2 == null
                    || !mc.player.getMainHandItem().is(tool) || mc.level.getGameTime() % 10 != 0) return;
            double[] x = {Math.min(pos1.getX(), pos2.getX()), Math.max(pos1.getX(), pos2.getX()) + 1};
            double[] y = {Math.min(pos1.getY(), pos2.getY()), Math.max(pos1.getY(), pos2.getY()) + 1};
            double[] z = {Math.min(pos1.getZ(), pos2.getZ()), Math.max(pos1.getZ(), pos2.getZ()) + 1};
            for (int i = 0; i < 2; i++) for (int j = 0; j < 2; j++) {
                for (double v = x[0]; v <= x[1]; v += 0.5) mc.level.addParticle(ParticleTypes.END_ROD, v, y[i], z[j], 0, 0, 0);
                for (double v = y[0]; v <= y[1]; v += 0.5) mc.level.addParticle(ParticleTypes.END_ROD, x[i], v, z[j], 0, 0, 0);
                for (double v = z[0]; v <= z[1]; v += 0.5) mc.level.addParticle(ParticleTypes.END_ROD, x[i], y[j], v, 0, 0, 0);
            }
        });

        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> {
            bot.stop(mc);
            pos1 = pos2 = null;
        });
    }
}
