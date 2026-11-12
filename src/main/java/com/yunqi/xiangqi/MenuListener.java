package com.yunqi.xiangqi;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;

/** 菜单点击：加入执子选择 / 认输确认。 */
public class MenuListener implements Listener {

    private final YunqiXiangqi plugin;

    public MenuListener(YunqiXiangqi plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof Menus.Holder holder)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        // 只处理点击菜单本体（点击窗口外部时 getClickedInventory 为 null）
        Inventory clicked = event.getClickedInventory();
        if (clicked == null || !clicked.equals(top)) {
            return;
        }
        int slot = event.getRawSlot();
        Game game = holder.game();
        switch (holder.type()) {
            case JOIN -> {
                Side side = holder.colorAt(slot);
                if (side != null && game != null) {
                    // 先关闭菜单再入座，避免坐骑状态与背包状态冲突
                    player.closeInventory();
                    plugin.getServer().getScheduler().runTask(plugin, () -> game.join(player, side));
                }
            }
            case CONFIRM -> {
                if (holder.isSurrenderSlot(slot)) {
                    player.closeInventory();
                    if (game != null) {
                        plugin.getServer().getScheduler().runTask(plugin, () -> game.surrender(player));
                    }
                } else if (holder.isStaySlot(slot)) {
                    player.closeInventory();
                    if (game != null) {
                        plugin.getServer().getScheduler().runTask(plugin, () -> game.stay(player));
                    }
                }
            }
            default -> {
            }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Menus.Holder) {
            event.setCancelled(true);
        }
    }
}
