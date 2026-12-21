package com.mapbot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.*;

// поиск пути (A*): ходьба, прыжки, вода, лестницы; в креативе полёт
public class Walker {
    // medium = вода или лестница: там двигаемся во все стороны, включая вверх и вниз
    record Node(BlockPos pos, double h, int gap, boolean medium) {}
    private record Open(Node node, double g, double f) {}

    private List<Node> path;
    private BlockPos goal;
    private int index, ticks, tap;
    private final Glider glider = new Glider();
    private int glideCooldown;
    public boolean jumping;
    public boolean freeze; // не крутим камеру, пока ставим блоки

    public void reset() {
        path = null;
        goal = null;
        jumping = false;
        tap = 0;
    }

    private double top(Level level, BlockPos p) {
        VoxelShape shape = level.getBlockState(p).getCollisionShape(level, p);
        return shape.isEmpty() ? 0 : shape.max(Direction.Axis.Y);
    }

    private boolean free(Level level, BlockPos p) {
        return top(level, p) == 0 && level.getFluidState(p).isEmpty();
    }

    private boolean passable(Level level, BlockPos p) {
        var fluid = level.getFluidState(p);
        return top(level, p) == 0 && (fluid.isEmpty() || fluid.is(FluidTags.WATER));
    }

    private Node nodeAt(Level level, BlockPos p) {
        var fluid = level.getFluidState(p);
        boolean water = fluid.is(FluidTags.WATER);
        if (!fluid.isEmpty() && !water) return null; // лава
        if (level.getBlockState(p).is(BlockTags.CLIMBABLE)) {
            BlockPos up = p.above();
            boolean ok = passable(level, up) || level.getBlockState(up).is(BlockTags.CLIMBABLE);
            return ok ? new Node(p, p.getY(), 0, true) : null;
        }
        double here = top(level, p);
        if (water && here == 0) return passable(level, p.above()) ? new Node(p, p.getY(), 0, true) : null;
        if (!free(level, p.above())) return null;
        if (here > 0) { // ковёр, нижняя плита
            if (here > 0.5625 || !free(level, p.above(2))) return null;
            return new Node(p, p.getY() + here, 0, false);
        }
        double below = top(level, p.below());
        if (below < 0.8 || below > 1.0) return null; // пустота, забор, стена
        return new Node(p, p.getY() - 1 + below, 0, false);
    }

    private List<Node> neighbours(Level level, Node from) {
        List<Node> out = new ArrayList<>();
        if (from.medium()) {
            for (Direction d : new Direction[]{Direction.UP, Direction.DOWN}) {
                Node n = nodeAt(level, from.pos().relative(d));
                if (n != null && n.medium()) out.add(n);
            }
        }
        int[] order = from.medium() ? new int[]{0, 1, -1, -2, -3} : new int[]{1, 0, -1, -2, -3};
        for (Direction d : Direction.Plane.HORIZONTAL) {
            boolean walkable = false;
            BlockPos next = from.pos().relative(d);
            for (int dy : order) {
                BlockPos q = next.above(dy);
                Node nd = nodeAt(level, q);
                if (nd == null) continue;
                double dh = nd.h() - from.h();
                if (dh > 1.25 || dh < -3.1) continue;
                if (dh > 0.6 && !from.medium() && !free(level, from.pos().above(2))) continue;
                if (dy < 0 && !(passable(level, next) && passable(level, next.above()))) continue;
                out.add(nd);
                walkable = dy >= -1;
                break;
            }
            if (walkable || from.medium() || !free(level, from.pos().above(2))) continue;
            for (int gap = 1; gap <= 3; gap++) { // перепрыгиваем яму
                BlockPos hole = from.pos().relative(d, gap);
                if (!free(level, hole) || !free(level, hole.above()) || !free(level, hole.above(2))) break;
                BlockPos land = from.pos().relative(d, gap + 1);
                for (int dy = gap == 1 ? 1 : 0; dy >= -1; dy--) {
                    Node nd = nodeAt(level, land.above(dy));
                    if (nd != null && !nd.medium() && nd.h() - from.h() <= 1.0) {
                        out.add(new Node(nd.pos(), nd.h(), gap, false));
                        break;
                    }
                }
            }
        }
        return out;
    }

    private List<Node> find(Level level, LocalPlayer player, BlockPos target, double reach) {
        boolean med = player.isInWater() || player.onClimbable();
        Node start = new Node(BlockPos.containing(player.getX(), player.getY() + 0.01, player.getZ()), player.getY(), 0, med);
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
                double g = cur.g() + (n.medium() ? 1.6 : 1) + n.gap() * 3 + Math.abs(n.h() - cur.node().h()) * 0.5;
                if (g >= cost.getOrDefault(n.pos(), Double.MAX_VALUE) || n.pos().equals(start.pos())) continue;
                cost.put(n.pos(), g);
                parent.put(n.pos(), cur.node());
                double rest = Math.max(0, Math.sqrt(n.pos().distSqr(target)) - reach);
                open.add(new Open(n, g, g + rest));
            }
        }
        return null;
    }

    // плавный поворот камеры: вбок по ходу движения, вверх и вниз на цель
    private double steer(LocalPlayer player, double diff, BlockPos target) {
        if (freeze) return diff;
        double turn = Math.max(-6, Math.min(6, diff * 0.15));
        player.setYRot(player.getYRot() + (float) turn);
        Vec3 eye = player.getEyePosition(), c = Vec3.atCenterOf(target);
        double hd = Math.hypot(c.x - eye.x, c.z - eye.z);
        if (hd > 0.5) {
            double wantPitch = Math.max(-60, Math.min(60, -Math.toDegrees(Math.atan2(c.y - eye.y, hd))));
            double dp = (wantPitch - player.getXRot()) * 0.12;
            player.setXRot(player.getXRot() + (float) Math.max(-4, Math.min(4, dp)));
        }
        return diff - turn;
    }

    // клавиши WASD относительно взгляда
    private int keys(Minecraft mc, double diff) {
        int step = (int) Math.round(diff / 45); // -4..4, плюс = вправо
        mc.options.keyUp.setDown(Math.abs(step) <= 1);
        mc.options.keyDown.setDown(Math.abs(step) >= 3);
        mc.options.keyRight.setDown(step >= 1 && step <= 3);
        mc.options.keyLeft.setDown(step <= -1 && step >= -3);
        return step;
    }

    private boolean edge(Level level, LocalPlayer p) {
        double[][] o = {{0.31, 0}, {-0.31, 0}, {0, 0.31}, {0, -0.31}};
        for (double[] d : o) {
            BlockPos b = BlockPos.containing(p.getX() + d[0], p.getY() - 0.5, p.getZ() + d[1]);
            if (top(level, b) == 0 && top(level, b.below()) == 0) return true;
        }
        return false;
    }

    // креатив: взлетаем двойным прыжком и летим к цели
    private boolean fly(Minecraft mc, BlockPos target, double reach) {
        LocalPlayer p = mc.player;
        if (p.onGround() && tap == 0) tap = 1;
        if (tap > 0) {
            mc.options.keyJump.setDown(tap == 1 || tap == 3);
            if (++tap > 6) tap = 0;
            return true;
        }
        Vec3 c = Vec3.atCenterOf(target);
        double dx = c.x - p.getX(), dz = c.z - p.getZ(), hd = Math.hypot(dx, dz);
        double dy = c.y + 0.6 - p.getY();
        boolean inside = p.getBoundingBox().intersects(new AABB(target));
        if (hd > 0.8) {
            double want = Math.toDegrees(Math.atan2(-dx, dz));
            double diff = ((want - p.getYRot()) % 360 + 540) % 360 - 180;
            int step = keys(mc, steer(p, diff, target));
            mc.options.keySprint.setDown(Math.abs(step) <= 1 && hd > 5);
        }
        if (dy > 0.3 || inside || p.horizontalCollision) mc.options.keyJump.setDown(true);
        else if (dy < -0.5) mc.options.keyShift.setDown(true);
        return true;
    }

    // false = пути нет
    public boolean go(Minecraft mc, BlockPos target, double reach) {
        LocalPlayer player = mc.player;
        if (MapBot.fly && player.isCreative()) {
            jumping = false;
            return fly(mc, target, reach);
        }
        if (glideCooldown > 0) glideCooldown--;
        if (glider.active()) { // летим на элитрах
            jumping = true;
            path = null;
            return glider.step(mc, target);
        }
        boolean grounded = player.onGround() || player.isInWater() || player.onClimbable();
        boolean changed = !target.equals(goal);
        if (path == null || (grounded && (changed || ++ticks > 60))) {
            path = find(mc.level, player, target, reach);
            goal = target;
            index = ticks = 0;
            jumping = false;
            if (path == null) {
                if (MapBot.elytra && glideCooldown <= 0 && glider.available(mc)) {
                    glideCooldown = 1200;
                    glider.begin();
                    jumping = true;
                    return glider.step(mc, target);
                }
                return false;
            }
        }
        Node node = path.get(index);
        double dx = node.pos().getX() + 0.5 - player.getX(), dz = node.pos().getZ() + 0.5 - player.getZ();
        double dist = Math.sqrt(dx * dx + dz * dz);
        boolean liquid = node.medium() || player.isInWater() || player.onClimbable();
        boolean arrived = node.medium()
                ? dist < 0.5 && Math.abs(player.getY() - node.h()) < 0.9
                : dist < 0.35 && Math.abs(player.getY() - node.h()) < 0.7 && player.onGround();
        if (arrived) {
            ticks = 0;
            jumping = false;
            if (++index >= path.size()) path = null;
            return true;
        }
        double want = Math.toDegrees(Math.atan2(-dx, dz));
        double diff = ((want - player.getYRot()) % 360 + 540) % 360 - 180;

        if (node.gap() > 0 && player.onGround() || (node.gap() > 0 && jumping)) { // прыжок через яму
            if (player.onGround() && Math.abs(diff) > 8) {
                jumping = false;
                player.setYRot(player.getYRot() + (float) Math.max(-15, Math.min(15, diff)));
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

        jumping = false;
        int step = keys(mc, steer(player, diff, target));

        if (liquid) { // плывём или лезем по лестнице, высота как у узла
            double dy = node.h() + 0.4 - player.getY();
            if (player.isInWater() && Math.abs(step) <= 1 && dist > 0.8) mc.options.keySprint.setDown(true);
            if (dy > 0.3) mc.options.keyJump.setDown(true);
            else if (dy < -0.4) mc.options.keyShift.setDown(true);
            return true;
        }

        if (player.onGround() && ((node.h() - player.getY() > 0.6 && dist < 1.4) || player.horizontalCollision))
            mc.options.keyJump.setDown(true);
        boolean sneak = MapBot.sneakEdge && player.onGround() && node.h() >= player.getY() - 0.6 && edge(mc.level, player);
        if (sneak) {
            mc.options.keyShift.setDown(true);
            player.setSprinting(false);
        } else if (Math.abs(step) <= 1 && index + 2 < path.size() && straight(node, path.get(index + 1), path.get(index + 2))) {
            mc.options.keySprint.setDown(true); // бежим по длинной ровной прямой
        } else {
            player.setSprinting(false);
        }
        return true;
    }

    private boolean straight(Node a, Node b, Node c) {
        return b.gap() == 0 && c.gap() == 0 && !b.medium() && !c.medium() && a.h() == b.h() && b.h() == c.h()
                && b.pos().subtract(a.pos()).equals(c.pos().subtract(b.pos()));
    }
}
