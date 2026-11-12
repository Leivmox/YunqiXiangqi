package com.yunqi.xiangqi;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 菜单构建：入座菜单（选执红/执黑）与认输确认菜单。
 */
public final class Menus {

    /** 菜单持有者：标菜单类型与所属对局。 */
    public static class Holder implements InventoryHolder {

        public enum Type {JOIN, CONFIRM}

        private final Type type;
        private final Game game;
        private final Map<Integer, Side> colorSlots = new HashMap<>();
        private final List<Integer> surrenderSlots = new ArrayList<>();
        private final List<Integer> staySlots = new ArrayList<>();
        private Inventory inventory;

        public Holder(Type type, Game game) {
            this.type = type;
            this.game = game;
        }

        public Type type() {
            return type;
        }

        public Game game() {
            return game;
        }

        void colorSlots(Map<Integer, Side> slots) {
            colorSlots.putAll(slots);
        }

        public Side colorAt(int slot) {
            return colorSlots.get(slot);
        }

        void surrenderSlots(List<Integer> slots) {
            surrenderSlots.addAll(slots);
        }

        void staySlots(List<Integer> slots) {
            staySlots.addAll(slots);
        }

        public boolean isSurrenderSlot(int slot) {
            return surrenderSlots.contains(slot);
        }

        public boolean isStaySlot(int slot) {
            return staySlots.contains(slot);
        }

        void inventory(Inventory inventory) {
            this.inventory = inventory;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private Menus() {
    }

    /** 入座菜单：选择执红 / 执黑（占用侧显示占用提示）。 */
    public static Inventory joinMenu(YunqiXiangqi plugin, Game game) {
        int size = Math.max(1, Math.min(6, plugin.getConfig().getInt("join-menu.rows", 3))) * 9;
        Holder holder = new Holder(Holder.Type.JOIN, game);
        Inventory inv = Bukkit.createInventory(holder, size, Text.color(plugin.raw("join-menu.title")));
        holder.inventory(inv);
        // 背景
        Material background = material(plugin, "join-menu.items.background.material", Material.GRAY_STAINED_GLASS_PANE);
        String backgroundName = plugin.raw("join-menu.items.background.display-name");
        Map<Integer, Side> colorSlots = new HashMap<>();
        for (Side side : Side.values()) {
            String key = side.key();
            int slot = clampSlot(plugin.getConfig().getInt("join-menu.items." + key + ".slot",
                    side == Side.RED ? 11 : 15), size);
            colorSlots.put(slot, side);
            Material icon = material(plugin, "join-menu.items." + key + ".material",
                    side == Side.RED ? Material.RED_CONCRETE : Material.BLACK_CONCRETE);
            String seatName = game.getSeatName(side);
            if (seatName != null) {
                inv.setItem(slot, item(plugin, icon, "join-menu.items.occupied.display-name",
                        "join-menu.items.occupied.lore",
                        "%color%", side.display(plugin), "%player%", seatName));
            } else {
                inv.setItem(slot, item(plugin, icon, "join-menu.items." + key + ".display-name",
                        "join-menu.items." + key + ".lore"));
            }
        }
        holder.colorSlots(colorSlots);
        for (int i = 0; i < size; i++) {
            if (inv.getItem(i) == null) {
                inv.setItem(i, item(plugin, background, backgroundName, null));
            }
        }
        return inv;
    }

    /** 认输确认菜单。 */
    public static Inventory confirmMenu(YunqiXiangqi plugin, Game game) {
        int size = Math.max(1, Math.min(6, plugin.getConfig().getInt("confirm-menu.rows", 1))) * 9;
        Holder holder = new Holder(Holder.Type.CONFIRM, game);
        Inventory inv = Bukkit.createInventory(holder, size, Text.color(plugin.raw("confirm-menu.title")));
        holder.inventory(inv);
        Material background = material(plugin, "confirm-menu.items.background.material", Material.GRAY_STAINED_GLASS_PANE);
        String backgroundName = plugin.raw("confirm-menu.items.background.display-name");
        Material surrender = material(plugin, "confirm-menu.items.surrender.material", Material.RED_STAINED_GLASS_PANE);
        Material stay = material(plugin, "confirm-menu.items.stay.material", Material.LIME_STAINED_GLASS_PANE);
        List<Integer> surrenderSlots = new ArrayList<>();
        for (int s : plugin.getConfig().getIntegerList("confirm-menu.items.surrender.slots")) {
            int slot = clampSlot(s, size);
            if (!surrenderSlots.contains(slot)) {
                surrenderSlots.add(slot);
            }
        }
        if (surrenderSlots.isEmpty()) {
            for (int i = 0; i <= size / 2 - 1; i++) {
                surrenderSlots.add(i);
            }
        }
        List<Integer> staySlots = new ArrayList<>();
        for (int s : plugin.getConfig().getIntegerList("confirm-menu.items.stay.slots")) {
            int slot = clampSlot(s, size);
            if (!staySlots.contains(slot)) {
                staySlots.add(slot);
            }
        }
        if (staySlots.isEmpty()) {
            for (int i = size / 2; i < size; i++) {
                staySlots.add(i);
            }
        }
        for (int slot : surrenderSlots) {
            inv.setItem(slot, item(plugin, surrender, "confirm-menu.items.surrender.display-name",
                    "confirm-menu.items.surrender.lore"));
        }
        for (int slot : staySlots) {
            inv.setItem(slot, item(plugin, stay, "confirm-menu.items.stay.display-name",
                    "confirm-menu.items.stay.lore"));
        }
        holder.surrenderSlots(surrenderSlots);
        holder.staySlots(staySlots);
        for (int i = 0; i < size; i++) {
            if (inv.getItem(i) == null) {
                inv.setItem(i, item(plugin, background, backgroundName, null));
            }
        }
        return inv;
    }

    private static int clampSlot(int slot, int size) {
        return Math.max(0, Math.min(size - 1, slot));
    }

    private static Material material(YunqiXiangqi plugin, String path, Material fallback) {
        Material m = Material.matchMaterial(plugin.raw(path));
        return m != null ? m : fallback;
    }

    /** 构造菜单物品（路径为空则跳过该部分）。 */
    private static ItemStack item(YunqiXiangqi plugin, Material material, String namePath, String lorePath,
                                   String... kv) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            String name = Text.color(Text.format(plugin.raw(namePath), kv));
            if (!name.isEmpty()) {
                meta.setDisplayName(name);
            }
            if (lorePath != null) {
                List<String> lore = plugin.getConfig().getStringList(lorePath);
                if (!lore.isEmpty()) {
                    List<String> colored = new ArrayList<>(lore.size());
                    for (String line : lore) {
                        colored.add(Text.color(Text.format(line, kv)));
                    }
                    meta.setLore(colored);
                }
            }
            stack.setItemMeta(meta);
        }
        return stack;
    }
}
