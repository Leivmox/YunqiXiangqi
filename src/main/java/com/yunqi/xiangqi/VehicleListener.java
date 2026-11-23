package com.yunqi.xiangqi;

import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;

/**
 * 座位状态保护：
 * 1. Shift 下座拦截（与 YunqiRenju 相同机制）——对局中取消下座并弹认输确认菜单；
 *    等待期（含对局结束后的重赛等待）直接离座。
 *    新版 Paper 玩家下车不再触发 VehicleExitEvent，必须监听 EntityDismountEvent。
 * 2. 已入座玩家禁止右键乘骑其他玩家（GSit 的 PlayerSit 走
 *    PlayerInteractAtEntityEvent 且在 HIGH/HIGHEST 优先级处理、ignoreCancelled=true，
 *    故在 LOW 优先级取消事件即可让 GSit 跳过；同时禁止他人乘骑已入座的玩家）。
 */
public class VehicleListener implements Listener {

    private final YunqiXiangqi plugin;

    public VehicleListener(YunqiXiangqi plugin) {
        this.plugin = plugin;
    }

    @EventHandler(ignoreCancelled = true)
    public void onDismount(EntityDismountEvent event) {
        if (!(event.getDismounted() instanceof ArmorStand stand)) {
            return;
        }
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        Game game = plugin.games().bySeat(stand);
        if (game == null || !game.isSeated(player)) {
            return;
        }
        if (game.getState() == Game.State.PLAYING) {
            // 对局中：取消下座，弹认输确认菜单（菜单内选择认输或继续）
            event.setCancelled(true);
            game.setConfirmedExit(player.getUniqueId(), true);
            player.openInventory(Menus.confirmMenu(plugin, game));
        } else {
            // 等待期：释放座位，正常下座
            game.idleLeave(player);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInteractAtEntity(PlayerInteractAtEntityEvent event) {
        blockPlayerRide(event);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        blockPlayerRide(event);
    }

    /** 已入座（等待/对局中）的玩家不能乘骑其他玩家，也不能被其他玩家乘骑。 */
    private void blockPlayerRide(PlayerInteractEntityEvent event) {
        if (!(event.getRightClicked() instanceof Player)) {
            return;
        }
        if (plugin.games().isPlaying(event.getPlayer())
                || plugin.games().isPlaying((Player) event.getRightClicked())) {
            event.setCancelled(true);
        }
    }
}
