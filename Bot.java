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
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.*;

public class Bot {
    public boolean running;
    private int wait, scanTimer, chestTime, stuck, cooldown, swapSlot;
    private BlockPos chest;
    private Item wanted;
    private final Walker walker = new Walker();
    private final Set<BlockPos> skipped = new HashSet<>(); // куда не смогли дойти
    private BlockPos lastTarget;
    private int quiet;
    private int idle, skipTimer;
    private final Set<Item> exhausted = new HashSet<>(); // в сундуках больше нет запаса
    private boolean opened;
    private final List<BlockPos> missing = new ArrayList<>();
    private final Set<BlockPos> visited = new HashSet<>();
    private final Set<Item> unavailable = new HashSet<>();

    public int remaining() {
        return missing.size();
    }

    public void start() {
        running = true;
        wait = scanTimer = stuck = cooldown = 0;
        chest = null;
        wanted = null;
        visited.clear();
        unavailable.clear();
        exhausted.clear();
        skipped.clear();
        walker.reset();
        MapBot.say("Старт");
    }

    public void stop(Minecraft mc) {
        if (!running) return;
        running = false;
        release(mc);
    }

    private void release(Minecraft mc) {
        mc.options.keyUp.setDown(false);
        mc.options.keyDown.setDown(false);
        mc.options.keyLeft.setDown(false);
        mc.options.keyRight.setDown(false);
        mc.options.keyJump.setDown(false);
        mc.options.keySprint.setDown(false);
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
        if (wait > 0 && !inChest) { wait--; return; }

        Level schem = schematic();
        if (schem == null) { MapBot.say("Не вижу схему Litematica"); stop(mc); return; }

        if (--scanTimer <= 0) { scan(mc, schem); scanTimer = 40; }
        missing.removeIf(p -> !needs(mc, schem, p));
        if (++skipTimer > 600) { skipped.clear(); skipTimer = 0; }

        if (chest != null) { refill(mc, schem, inChest); return; }

        if (missing.isEmpty()) {
            scan(mc, schem);
            if (missing.isEmpty()) { MapBot.say("Рядом всё построено (или схема не загружена)"); stop(mc); }
            return;
        }

        // принтер: ставим всё, до чего достаём, даже на ходу
        if (!inChest && !walker.jumping && print(mc, schem)) return;

        // какой-то блок кончился: сразу идём за ним в сундуки
        if (!walker.jumping && scanTimer % 10 == 0 && player.getInventory().getFreeSlot() >= 0) {
            for (Item need : needed(schem).keySet()) {
                if (!low(player, schem, need)) continue;
                if (!MapBot.containers().isEmpty()) {
                    wanted = need;
                    nextChest(mc, schem);
                    return;
                }
                break;
            }
        }
        if (missing.isEmpty()) return;

        walker.freeze = quiet > 0;
        if (quiet > 0) quiet--;
        Vec3 pos = player.position();
        BlockPos target = null;
        double best = Double.MAX_VALUE;
        boolean haveItems = false;
        for (BlockPos p : missing) {
            if (find(player, item(schem, p)) < 0) continue;
            haveItems = true;
            if (skipped.contains(p) || support(mc, p) == null) continue;
            // сначала нижние слои, потом ближайшие
            double d = p.getY() * 100000.0 + p.distToCenterSqr(pos);
            if (d < best) { best = d; target = p; }
        }

        if (target != null) {
            idle = target.equals(lastTarget) ? idle + 1 : 0;
            lastTarget = target;
            if (!walker.go(mc, target, 3.8) || (idle > 300 && !walker.jumping)) {
                skipped.add(target);
                walker.reset();
            }
        } else if (!haveItems) {
            wanted = item(schem, missing.get(0));
            nextChest(mc, schem);
        } else {
            MapBot.say("Не могу дойти или не на что поставить остальные блоки");
            stop(mc);
        }
    }

    private Direction support(Minecraft mc, BlockPos p) {
        for (Direction d : Direction.values()) // DOWN идёт первым
            if (!mc.level.getBlockState(p.relative(d)).canBeReplaced()) return d;
        return null;
    }

    private boolean blocked(Minecraft mc, Level schem, BlockPos p) {
        return !schem.getBlockState(p).getCollisionShape(mc.level, p).isEmpty()
                && mc.player.getBoundingBox().intersects(new AABB(p));
    }

    // true = перекладываем предмет в хотбар, ждём
    private boolean print(Minecraft mc, Level schem) {
        if (cooldown > 0) { cooldown--; return false; }
        LocalPlayer player = mc.player;
        Vec3 eye = player.getEyePosition();
        List<BlockPos> near = new ArrayList<>();
        for (BlockPos p : missing)
            if (eye.distanceToSqr(Vec3.atCenterOf(p)) <= 20) near.add(p);
        near.sort(Comparator.comparingDouble(p -> eye.distanceToSqr(Vec3.atCenterOf(p))));

        int placed = 0;
        for (BlockPos target : near) {
            if (placed >= MapBot.perStep) break;
            int slot = find(player, item(schem, target));
            Direction d = support(mc, target);
            if (slot < 0 || d == null || blocked(mc, schem, target)) continue;
            if (slot >= 9) {
                if (placed > 0) break;
                mc.gameMode.handleInventoryMouseClick(player.inventoryMenu.containerId, slot, swapSlot, ClickType.SWAP, player);
                swapSlot = (swapSlot + 1) % 9;
                wait = 1;
                return true;
            }
            player.getInventory().setSelectedSlot(slot);
            BlockPos base = target.relative(d);
            Direction face = d.getOpposite();
            Vec3 hit = Vec3.atCenterOf(base).add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
            mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, new BlockHitResult(hit, face, base, false));
            player.swing(InteractionHand.MAIN_HAND);
            missing.remove(target);
            placed++;
        }
        if (placed > 0) { cooldown = MapBot.delay; quiet = 8; }
        return false;
    }

    // какие блоки из схемы ещё не поставлены рядом
    public Map<Item, Integer> listBlocks(Minecraft mc) {
        Map<Item, Integer> map = new LinkedHashMap<>();
        Level schem = schematic();
        if (schem == null || mc.player == null) return map;
        BlockPos c = mc.player.blockPosition();
        for (BlockPos p : BlockPos.betweenClosed(c.offset(-64, -8, -64), c.offset(64, 8, 64))) {
            Item item = item(schem, p);
            if (item != Items.AIR && mc.level.getBlockState(p).canBeReplaced()) map.merge(item, 1, Integer::sum);
        }
        return map;
    }

    private boolean needs(Minecraft mc, Level schem, BlockPos p) {
        Item item = item(schem, p);
        return item != Items.AIR && !MapBot.disabled.contains(item) && !unavailable.contains(item) && mc.level.getBlockState(p).canBeReplaced();
    }

    private Item item(Level schem, BlockPos p) {
        return schem.getBlockState(p).getBlock().asItem();
    }

    private void scan(Minecraft mc, Level schem) {
        missing.clear();
        BlockPos c = mc.player.blockPosition();
        for (BlockPos p : BlockPos.betweenClosed(c.offset(-64, -8, -64), c.offset(64, 8, 64))) {
            if (needs(mc, schem, p)) missing.add(p.immutable());
        }
    }

    private int find(LocalPlayer player, Item item) {
        for (int i = 0; i < 36; i++)
            if (player.getInventory().getItem(i).is(item)) return i;
        return -1;
    }

    private Map<Item, Integer> needed(Level schem) {
        Map<Item, Integer> map = new LinkedHashMap<>();
        for (BlockPos p : missing) map.merge(item(schem, p), 1, Integer::sum);
        return map;
    }

    // пора ли идти за этим блоком
    private boolean low(LocalPlayer player, Level schem, Item item) {
        int have = 0;
        for (int i = 0; i < 36; i++) {
            var s = player.getInventory().getItem(i);
            if (s.is(item)) have += s.getCount();
        }
        int limit = exhausted.contains(item) ? 0 : MapBot.refillAt;
        return have <= limit && have < needed(schem).getOrDefault(item, 0);
    }

    private void nextChest(Minecraft mc, Level schem) {
        if (mc.player.getInventory().getFreeSlot() < 0) {
            MapBot.say("Инвентарь забит ненужными предметами, освободи место");
            stop(mc);
            return;
        }
        List<BlockPos> sources = MapBot.containers();
        chest = sources.stream()
                .filter(p -> !visited.contains(p))
                .min(Comparator.comparingDouble(p -> p.distSqr(mc.player.blockPosition())))
                .orElse(null);
        opened = false;
        chestTime = 0;
        if (chest != null) return;
        if (sources.isEmpty()) { MapBot.say("Выдели стрелой область с сундуками (левый и правый клик)"); stop(mc); return; }
        // обошли все сундуки: если блок ещё есть в инвентаре, достраиваем им
        if (wanted != null && find(mc.player, wanted) >= 0) exhausted.add(wanted);
        else if (wanted != null && unavailable.add(wanted))
            MapBot.say("Нет в сундуках: " + wanted.getName(wanted.getDefaultInstance()).getString());
        wanted = null;
        visited.clear();
    }

    private void refill(Minecraft mc, Level schem, boolean inChest) {
        LocalPlayer player = mc.player;
        if (inChest) {
            opened = true;
            // берём сразу, как только сервер прислал содержимое (пустой сундук ждём 8 тиков)
            boolean loaded = player.containerMenu.slots.stream()
                    .anyMatch(s -> s.container != player.getInventory() && !s.getItem().isEmpty());
            if (!loaded && ++chestTime < 8) return;
            Map<Item, Integer> need = new HashMap<>();
            need.putAll(needed(schem));
            int limit = Math.max(1, 32 / Math.max(1, need.size())) * 64;
            need.replaceAll((k, v) -> Math.min(v, Math.max(limit, MapBot.refillAt + 64)));
            for (int i = 0; i < 36; i++) {
                var s = player.getInventory().getItem(i);
                need.computeIfPresent(s.getItem(), (k, v) -> v - s.getCount());
            }
            var menu = player.containerMenu;
            for (var slot : menu.slots) {
                if (player.getInventory().getFreeSlot() < 0) break;
                if (slot.container == player.getInventory()) continue;
                var stack = slot.getItem();
                Item item = stack.getItem();
                int count = stack.getCount();
                if (need.getOrDefault(item, 0) <= 0) continue;
                mc.gameMode.handleInventoryMouseClick(menu.containerId, slot.index, 0, ClickType.QUICK_MOVE, player);
                need.merge(item, -count, Integer::sum);
            }
            player.closeContainer();
            finishChest();
            return;
        }
        if (opened || ++chestTime > 600) { finishChest(); return; } // не дошли или окно закрылось
        Vec3 center = Vec3.atCenterOf(chest);
        if (walker.jumping || player.getEyePosition().distanceTo(center) > 4.0) {
            if (!walker.go(mc, chest, 3.8)) { MapBot.say("Не могу дойти до сундука"); finishChest(); }
        } else {
            selectNonBlock(player);
            mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND,
                    new BlockHitResult(center, Direction.UP, chest, false));
            wait = 4;
        }
    }

    // с блоком в руке сундук открывается так же, но берём пустую ячейку, если есть
    private void selectNonBlock(LocalPlayer player) {
        for (int i = 0; i < 9; i++)
            if (player.getInventory().getItem(i).isEmpty()) { player.getInventory().setSelectedSlot(i); return; }
    }

    private void finishChest() {
        visited.add(chest);
        chest = null;
        wait = 1;
        Level schem = schematic();
        if (wanted != null && schem != null && !low(Minecraft.getInstance().player, schem, wanted)) {
            wanted = null;
            visited.clear();
        }
    }
}
