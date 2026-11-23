package com.yunqi.xiangqi;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** 菜单点击：加入执子选择 / 认输确认。 */
public class MenuListener implements Listener {

    private final YunqiXiangqi plugin;
    /** 点击菜单按钮引发的主动关闭（区别于玩家 ESC 关闭，后者视同"继续对局"）。 */
    private final Set<UUID> selfClosing = new HashSet<>();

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
                    selfClosing.add(player.getUniqueId());
                    player.closeInventory();
                    if (game != null) {
                        plugin.getServer().getScheduler().runTask(plugin, () -> game.surrender(player));
                    }
                } else if (holder.isStaySlot(slot)) {
                    selfClosing.add(player.getUniqueId());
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
    public void onClose(InventoryCloseEvent event) {
        if (!(event.getInventory().getHolder() instanceof Menus.Holder holder)) {
            return;
        }
        if (holder.type() != Menus.Holder.Type.CONFIRM) {
            return;
        }
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }
        if (selfClosing.remove(player.getUniqueId())) {
            return; // 点按钮引发的关闭，由对应点击分支处理
        }
        Game game = holder.game();
        if (game != null && player.isOnline() && game.isConfirmedExit(player.getUniqueId())) {
            // ESC 关闭认输菜单：视同"继续对局"，取消投降回座继续
            game.setConfirmedExit(player.getUniqueId(), false);
            plugin.getServer().getScheduler().runTask(plugin, () -> game.stay(player));
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Menus.Holder) {
            event.setCancelled(true);
        }
    }
}
