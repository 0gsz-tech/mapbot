package com.mapbot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.*;

public class Bot {
    public boolean running;
    private int wait, scanTimer, chestTime, stuck;
    private BlockPos chest;
    private boolean opened;
    private final List<BlockPos> missing = new ArrayList<>();
    private final Set<BlockPos> visited = new HashSet<>();
    private final Set<Item> unavailable = new HashSet<>();

    public void start() {
        running = true;
        wait = scanTimer = stuck = 0;
        chest = null;
        visited.clear();
        unavailable.clear();
        MapBot.say("Старт");
    }

    public void stop(Minecraft mc) {
        if (!running) return;
        running = false;
        release(mc);
        MapBot.say("Стоп");
    }

    private void release(Minecraft mc) {
        mc.options.keyUp.setDown(false);
        mc.options.keyDown.setDown(false);
        mc.options.keyJump.setDown(false);
    }

    // Мир схемы Litematica (через reflection, чтобы не подключать её при сборке)
    private Level schematic() {
        try {
            return (Level) Class.forName("fi.dy.masa.litematica.world.SchematicWorldHandler")
                    .getMethod("getSchematicWorld").invoke(null);
        } catch (Exception e) {
            return null;
        }
    }

    public void tick(Minecraft mc) {
        LocalPlayer player = mc.player;
        if (!running || player == null || mc.level == null) return;
        release(mc);
        if (player.isDeadOrDying()) { stop(mc); return; }

        var menu = player.containerMenu;
        boolean inChest = menu instanceof ChestMenu || menu instanceof ShulkerBoxMenu;
        if (mc.screen != null && !inChest) return;
        if (wait > 0) { wait--; return; }

        Level schem = schematic();
        if (schem == null) { MapBot.say("Не вижу схему Litematica"); stop(mc); return; }

        if (--scanTimer <= 0) { scan(mc, schem); scanTimer = 40; }
        missing.removeIf(p -> !needs(mc, schem, p));

        if (chest != null) { refill(mc, schem, inChest); return; }

        if (missing.isEmpty()) {
            scan(mc, schem);
            if (missing.isEmpty()) { MapBot.say("Рядом всё построено (или схема не загружена)"); stop(mc); }
            return;
        }

        Vec3 pos = player.position();
        BlockPos target = null, close = null;
        double best = Double.MAX_VALUE;
        for (BlockPos p : missing) {
            if (find(player, item(schem, p)) < 0) continue;
            double dx = p.getX() + 0.5 - pos.x, dz = p.getZ() + 0.5 - pos.z;
            double d = dx * dx + dz * dz;
            if (d < 1.7) { close = p; continue; }
            if (d < best) { best = d; target = p; }
        }

        if (target == null) {
            if (close != null) { // стоим на месте блока: отходим назад
                look(player, Vec3.atCenterOf(close));
                if (safe(mc, pos.subtract(forward(player)))) mc.options.keyDown.setDown(true);
                else mc.options.keyUp.setDown(safe(mc, pos.add(forward(player))));
                return;
            }
            nextChest(mc, schem);
            return;
        }

        if (player.getEyePosition().distanceTo(Vec3.atCenterOf(target)) > 4.0) {
            walk(mc, Vec3.atCenterOf(target));
        } else {
            place(mc, schem, target);
        }
    }

    private boolean needs(Minecraft mc, Level schem, BlockPos p) {
        Item item = item(schem, p);
        return item != Items.AIR && !unavailable.contains(item) && mc.level.getBlockState(p).canBeReplaced();
    }

    private Item item(Level schem, BlockPos p) {
        return schem.getBlockState(p).getBlock().asItem();
    }

    private void scan(Minecraft mc, Level schem) {
        missing.clear();
        BlockPos c = mc.player.blockPosition();
        for (BlockPos p : BlockPos.betweenClosed(c.offset(-64, -3, -64), c.offset(64, 2, 64))) {
            if (needs(mc, schem, p)) missing.add(p.immutable());
        }
    }

    private int find(LocalPlayer player, Item item) {
        for (int i = 0; i < 36; i++)
            if (player.getInventory().getItem(i).is(item)) return i;
        return -1;
    }

    private void place(Minecraft mc, Level schem, BlockPos target) {
        LocalPlayer player = mc.player;
        int slot = find(player, item(schem, target));
        if (slot >= 9) { // переносим из инвентаря в хотбар (8-й слот)
            mc.gameMode.handleInventoryMouseClick(player.inventoryMenu.containerId, slot, 7, ClickType.SWAP, player);
            wait = 3;
            return;
        }
        player.getInventory().setSelectedSlot(slot);
        for (Direction d : Direction.values()) { // DOWN идёт первым
            BlockPos support = target.relative(d);
            if (mc.level.getBlockState(support).canBeReplaced()) continue;
            Direction face = d.getOpposite();
            Vec3 hit = Vec3.atCenterOf(support).add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
            look(player, hit);
            mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, new BlockHitResult(hit, face, support, false));
            player.swing(InteractionHand.MAIN_HAND);
            wait = MapBot.delay;
            missing.remove(target);
            return;
        }
        missing.remove(target); // не на что поставить, вернёмся после пересканирования
    }

    private void nextChest(Minecraft mc, Level schem) {
        if (mc.player.getInventory().getFreeSlot() < 0) {
            MapBot.say("Инвентарь забит ненужными предметами, освободи место");
            stop(mc);
            return;
        }
        chest = MapBot.containers.stream()
                .filter(p -> !visited.contains(p))
                .min(Comparator.comparingDouble(p -> p.distSqr(mc.player.blockPosition())))
                .orElse(null);
        opened = false;
        chestTime = 0;
        if (chest != null) return;
        if (MapBot.containers.isEmpty()) { MapBot.say("Сначала выдели сундуки стрелой"); stop(mc); return; }
        for (BlockPos p : missing) {
            Item item = item(schem, p);
            if (find(mc.player, item) < 0 && unavailable.add(item))
                MapBot.say("Нет в сундуках: " + item.getName(item.getDefaultInstance()).getString());
        }
        visited.clear();
    }

    private void refill(Minecraft mc, Level schem, boolean inChest) {
        LocalPlayer player = mc.player;
        if (inChest) {
            opened = true;
            if (++chestTime < 5) return; // ждём содержимое от сервера
            Map<Item, Integer> need = new HashMap<>();
            for (BlockPos p : missing) need.merge(item(schem, p), 1, Integer::sum);
            for (int i = 0; i < 36; i++) {
                var s = player.getInventory().getItem(i);
                need.computeIfPresent(s.getItem(), (k, v) -> v - s.getCount());
            }
            var menu = player.containerMenu;
            if (player.getInventory().getFreeSlot() >= 0) {
                for (var slot : menu.slots) {
                    if (slot.container == player.getInventory()) continue;
                    if (need.getOrDefault(slot.getItem().getItem(), 0) <= 0) continue;
                    mc.gameMode.handleInventoryMouseClick(menu.containerId, slot.index, 0, ClickType.QUICK_MOVE, player);
                    wait = 3;
                    return;
                }
            }
            player.closeContainer();
            finishChest();
            return;
        }
        if (opened || ++chestTime > 600) { finishChest(); return; } // не дошли или окно закрылось
        Vec3 center = Vec3.atCenterOf(chest);
        if (player.getEyePosition().distanceTo(center) > 4.0) {
            walk(mc, center);
        } else {
            look(player, center);
            mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND,
                    new BlockHitResult(center, Direction.UP, chest, false));
            wait = 10;
        }
    }

    private void finishChest() {
        visited.add(chest);
        chest = null;
        wait = 5;
        // если что-то получили, в следующий раз можно снова идти в этот сундук
        Minecraft mc = Minecraft.getInstance();
        Level schem = schematic();
        if (schem != null && missing.stream().anyMatch(p -> find(mc.player, item(schem, p)) >= 0)) visited.clear();
    }

    private void look(LocalPlayer player, Vec3 to) {
        Vec3 d = to.subtract(player.getEyePosition());
        player.setYRot((float) Math.toDegrees(Math.atan2(-d.x, d.z)));
        player.setXRot((float) -Math.toDegrees(Math.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z))));
    }

    private Vec3 forward(LocalPlayer player) {
        double yaw = Math.toRadians(player.getYRot());
        return new Vec3(-Math.sin(yaw) * 0.8, 0, Math.cos(yaw) * 0.8);
    }

    // защита от падения: под точкой должен быть блок не ниже чем на 2
    private boolean safe(Minecraft mc, Vec3 p) {
        BlockPos b = BlockPos.containing(p);
        for (int i = 0; i <= 2; i++)
            if (!mc.level.getBlockState(b.below(i)).getCollisionShape(mc.level, b.below(i)).isEmpty()) return true;
        return false;
    }

    private void walk(Minecraft mc, Vec3 to) {
        LocalPlayer player = mc.player;
        look(player, new Vec3(to.x, player.getEyeY(), to.z));
        if (!safe(mc, player.position().add(forward(player)))) {
            MapBot.say("Впереди обрыв, останавливаюсь");
            stop(mc);
            return;
        }
        mc.options.keyUp.setDown(true);
        if (player.horizontalCollision) {
            mc.options.keyJump.setDown(true);
            if (++stuck > 100) { MapBot.say("Застрял"); stop(mc); }
        } else {
            stuck = 0;
        }
    }
}
