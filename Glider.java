package com.mapbot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

// полёт на элитрах с фейерверками: надеть, взлететь, долететь, приземлиться, вернуть нагрудник
public class Glider {
    private enum Phase { IDLE, EQUIP, TAKEOFF, GLIDE, UNEQUIP }

    private Phase phase = Phase.IDLE;
    private int t, wait, rocketCd, restoreSlot = -1;
    private boolean jumped;

    public boolean active() { return phase != Phase.IDLE; }

    private int slotOf(LocalPlayer p, Item item) {
        for (int i = 0; i < 36; i++)
            if (p.getInventory().getItem(i).is(item)) return i;
        return -1;
    }

    private int hotbarRocket(LocalPlayer p) {
        for (int i = 0; i < 9; i++)
            if (p.getInventory().getItem(i).is(Items.FIREWORK_ROCKET)) return i;
        return -1;
    }

    public boolean available(Minecraft mc) {
        LocalPlayer p = mc.player;
        boolean elytra = p.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA) || slotOf(p, Items.ELYTRA) >= 0;
        return elytra && slotOf(p, Items.FIREWORK_ROCKET) >= 0;
    }

    public void begin() {
        phase = Phase.EQUIP;
        t = wait = rocketCd = 0;
        restoreSlot = -1;
        jumped = false;
        MapBot.say("Лечу на элитрах");
    }

    private void finish() {
        phase = Phase.IDLE;
        restoreSlot = -1;
    }

    // false = лететь не получается
    public boolean step(Minecraft mc, BlockPos target) {
        LocalPlayer p = mc.player;
        if (wait > 0) { wait--; return true; }
        int cid = p.inventoryMenu.containerId;
        switch (phase) {
            case EQUIP -> {
                if (p.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) { phase = Phase.TAKEOFF; t = 0; return true; }
                int e = slotOf(p, Items.ELYTRA);
                if (e < 0) { finish(); return false; }
                if (e >= 9) { // сначала в хотбар, ячейка 8
                    mc.gameMode.handleInventoryMouseClick(cid, e, 8, ClickType.SWAP, p);
                } else {
                    mc.gameMode.handleInventoryMouseClick(cid, 6, e, ClickType.SWAP, p);
                    restoreSlot = e;
                }
                wait = 2;
                return true;
            }
            case TAKEOFF -> {
                int rs = slotOf(p, Items.FIREWORK_ROCKET);
                if (rs < 0) { phase = Phase.UNEQUIP; return false; }
                if (rs >= 9) {
                    mc.gameMode.handleInventoryMouseClick(cid, rs, 7, ClickType.SWAP, p);
                    wait = 1;
                    return true;
                }
                p.getInventory().setSelectedSlot(rs);
                if (p.isFallFlying()) { phase = Phase.GLIDE; t = 0; return true; }
                if (++t > 100) { phase = Phase.UNEQUIP; t = 0; return false; }
                if (p.onGround() && !jumped) {
                    mc.options.keyJump.setDown(true); // прыжок
                    jumped = true;
                } else if (!p.onGround() && jumped && p.getDeltaMovement().y < 0) {
                    mc.options.keyJump.setDown(true); // второе нажатие в воздухе включает планирование
                } else if (p.onGround() && jumped && t % 10 == 0) {
                    jumped = false;
                }
                return true;
            }
            case GLIDE -> {
                t++;
                if (!p.isFallFlying()) {
                    if (p.onGround() || t > 1500) { phase = Phase.UNEQUIP; t = 0; }
                    return true;
                }
                Vec3 pos = p.position();
                double dx = target.getX() + 0.5 - pos.x, dz = target.getZ() + 0.5 - pos.z;
                double hd = Math.hypot(dx, dz);
                double speed = p.getDeltaMovement().horizontalDistance();
                double aimY = target.getY() + 1 + (hd > 30 ? 8 : hd > 12 ? 3 : 0);
                double wantPitch = -Math.toDegrees(Math.atan2(aimY - pos.y, Math.max(hd, 1)));
                wantPitch = Math.max(-30, Math.min(40, wantPitch));
                if (hd < 14) wantPitch = Math.max(-5, Math.min(15, wantPitch)); // заходим на посадку полого
                if (speed < 0.5 && hd > 14) wantPitch = Math.max(wantPitch, 12);   // не теряем скорость
                double want = Math.toDegrees(Math.atan2(-dx, dz));
                double diff = ((want - p.getYRot()) % 360 + 540) % 360 - 180;
                p.setYRot(p.getYRot() + (float) Math.max(-10, Math.min(10, diff * 0.2)));
                p.setXRot(p.getXRot() + (float) Math.max(-4, Math.min(4, (wantPitch - p.getXRot()) * 0.15)));
                int rs = hotbarRocket(p);
                if (rs >= 0) p.getInventory().setSelectedSlot(rs);
                if (rocketCd > 0) rocketCd--;
                else if (rs >= 0 && speed < 0.9 && hd > 20) {
                    mc.gameMode.useItem(p, InteractionHand.MAIN_HAND);
                    rocketCd = 40;
                }
                return true;
            }
            case UNEQUIP -> {
                if (!p.onGround() && !p.isInWater() && ++t < 300) return true;
                if (restoreSlot >= 0 && p.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA))
                    mc.gameMode.handleInventoryMouseClick(cid, 6, restoreSlot, ClickType.SWAP, p);
                finish();
                return true;
            }
            default -> { return true; }
        }
    }
}
