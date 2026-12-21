package com.mapbot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.*;

// поиск пути (A*) и ходьба по нему
public class Walker {
    record Node(BlockPos pos, double h, int gap) {}
    private record Open(Node node, double g, double f) {}

    private List<Node> path;
    private BlockPos goal;
    private int index, ticks;
    public boolean jumping;
    public boolean freeze; // не крутим камеру, пока ставим блоки

    public void reset() {
        path = null;
        goal = null;
        jumping = false;
    }

    private double top(Level level, BlockPos p) {
        VoxelShape shape = level.getBlockState(p).getCollisionShape(level, p);
        return shape.isEmpty() ? 0 : shape.max(Direction.Axis.Y);
    }

    private boolean free(Level level, BlockPos p) {
        return top(level, p) == 0 && level.getFluidState(p).isEmpty();
    }

    // высота ног, если здесь можно стоять, иначе null
    private Double floor(Level level, BlockPos p) {
        if (!level.getFluidState(p).isEmpty() || !free(level, p.above())) return null;
        double here = top(level, p);
        if (here > 0) {
            if (here > 0.5625 || !free(level, p.above(2))) return null; // ковёр, нижняя плита
            return p.getY() + here;
        }
        double below = top(level, p.below());
        if (below < 0.8 || below > 1.0) return null; // пустота или забор/стена
        return p.getY() - 1 + below;
    }

    private List<Node> neighbours(Level level, Node from) {
        List<Node> out = new ArrayList<>();
        for (Direction d : Direction.Plane.HORIZONTAL) {
            boolean walkable = false;
            BlockPos next = from.pos().relative(d);
            for (int dy = 1; dy >= -3; dy--) {
                BlockPos q = next.above(dy);
                Double h = floor(level, q);
                if (h == null) continue;
                double dh = h - from.h();
                if (dh > 1.25 || dh < -3.1) continue;
                if (dh > 0.6 && !free(level, from.pos().above(2))) continue;
                if (dy < 0 && !(free(level, next) && free(level, next.above()))) continue;
                out.add(new Node(q, h, 0));
                walkable = dy >= -1;
                break;
            }
            if (walkable || !free(level, from.pos().above(2))) continue;
            for (int gap = 1; gap <= 3; gap++) { // перепрыгиваем яму
                BlockPos hole = from.pos().relative(d, gap);
                if (!free(level, hole) || !free(level, hole.above()) || !free(level, hole.above(2))) break;
                BlockPos land = from.pos().relative(d, gap + 1);
                for (int dy = gap == 1 ? 1 : 0; dy >= -1; dy--) {
                    Double h = floor(level, land.above(dy));
                    if (h != null && h - from.h() <= 1.0) {
                        out.add(new Node(land.above(dy), h, gap));
                        break;
                    }
                }
            }
        }
        return out;
    }

    private List<Node> find(Level level, LocalPlayer player, BlockPos target, double reach) {
        Node start = new Node(BlockPos.containing(player.getX(), player.getY() + 0.01, player.getZ()), player.getY(), 0);
        Vec3 center = Vec3.atCenterOf(target);
        PriorityQueue<Open> open = new PriorityQueue<>(Comparator.comparingDouble(Open::f));
        Map<BlockPos, Node> parent = new HashMap<>();
        Map<BlockPos, Double> cost = new HashMap<>();
        open.add(new Open(start, 0, 0));
        cost.put(start.pos(), 0.0);
        for (int i = 0; i < 6000 && !open.isEmpty(); i++) {
            Open cur = open.poll();
            BlockPos p = cur.node().pos();
            Vec3 eye = new Vec3(p.getX() + 0.5, cur.node().h() + 1.62, p.getZ() + 0.5);
            boolean inside = p.getX() == target.getX() && p.getZ() == target.getZ()
                    && target.getY() >= p.getY() && target.getY() <= p.getY() + 1;
            if (!inside && eye.distanceTo(center) <= reach) {
                LinkedList<Node> result = new LinkedList<>();
                for (Node n = cur.node(); n != null; n = parent.get(n.pos())) result.addFirst(n);
                return result;
            }
            for (Node n : neighbours(level, cur.node())) {
                double g = cur.g() + 1 + n.gap() * 3 + Math.abs(n.h() - cur.node().h()) * 0.5;
                if (g >= cost.getOrDefault(n.pos(), Double.MAX_VALUE) || n.pos().equals(start.pos())) continue;
                cost.put(n.pos(), g);
                parent.put(n.pos(), cur.node());
                double rest = Math.max(0, Math.sqrt(n.pos().distSqr(target)) - reach);
                open.add(new Open(n, g, g + rest));
            }
        }
        return null;
    }

    // false = пути нет
    public boolean go(Minecraft mc, BlockPos target, double reach) {
        LocalPlayer player = mc.player;
        boolean changed = !target.equals(goal);
        if (path == null || (player.onGround() && (changed || ++ticks > 60))) {
            path = find(mc.level, player, target, reach);
            goal = target;
            index = ticks = 0;
            jumping = false;
            if (path == null) return false;
        }
        Node node = path.get(index);
        double dx = node.pos().getX() + 0.5 - player.getX(), dz = node.pos().getZ() + 0.5 - player.getZ();
        double dist = Math.sqrt(dx * dx + dz * dz);
        if (dist < 0.35 && Math.abs(player.getY() - node.h()) < 0.7 && player.onGround()) {
            ticks = 0;
            jumping = false;
            if (++index >= path.size()) { path = null; return true; }
            return true;
        }
        double want = Math.toDegrees(Math.atan2(-dx, dz));
        double diff = ((want - player.getYRot()) % 360 + 540) % 360 - 180;

        if (node.gap() > 0) { // прыжок через яму: плавно поворачиваемся вперёд
            if (player.onGround() && Math.abs(diff) > 8) {
                jumping = false;
                player.setYRot(player.getYRot() + (float) Math.max(-30, Math.min(30, diff)));
                return true;
            }
            jumping = true;
            mc.options.keyUp.setDown(true);
            mc.options.keySprint.setDown(node.gap() >= 2);
            if (node.gap() == 1) player.setSprinting(false);
            BlockPos ahead = BlockPos.containing(player.getX() + dx / dist * 0.4, player.getY() - 0.2,
                    player.getZ() + dz / dist * 0.4);
            if (player.onGround() && top(mc.level, ahead) == 0) mc.options.keyJump.setDown(true);
            return true;
        }

        if (!freeze) { // плавно поворачиваем камеру по ходу движения
            double turn = Math.max(-12, Math.min(12, diff * 0.3));
            player.setYRot(player.getYRot() + (float) turn);
            diff -= turn;
        }
        int step = (int) Math.round(diff / 45); // -4..4, плюс = вправо
        mc.options.keyUp.setDown(Math.abs(step) <= 1);
        mc.options.keyDown.setDown(Math.abs(step) >= 3);
        mc.options.keyRight.setDown(step >= 1 && step <= 3);
        mc.options.keyLeft.setDown(step <= -1 && step >= -3);
        if (player.onGround() && ((node.h() - player.getY() > 0.6 && dist < 1.4) || player.horizontalCollision))
            mc.options.keyJump.setDown(true);
        // бежим только по длинной ровной прямой
        if (Math.abs(step) <= 1 && index + 2 < path.size() && straight(node, path.get(index + 1), path.get(index + 2)))
            mc.options.keySprint.setDown(true);
        else player.setSprinting(false);
        return true;
    }

    private boolean straight(Node a, Node b, Node c) {
        return b.gap() == 0 && c.gap() == 0 && a.h() == b.h() && b.h() == c.h()
                && b.pos().subtract(a.pos()).equals(c.pos().subtract(b.pos()));
    }
}
