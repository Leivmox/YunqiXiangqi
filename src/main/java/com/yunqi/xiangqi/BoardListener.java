package com.yunqi.xiangqi;

import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;

/** 右键棋盘（Interaction 实体）打开加入菜单。 */
public class BoardListener implements Listener {

    private final YunqiXiangqi plugin;

    public BoardListener(YunqiXiangqi plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onRightClick(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        if (!(event.getRightClicked() instanceof Interaction interaction)) {
            return;
        }
        Game game = plugin.games().byInteraction(interaction.getUniqueId());
        if (game == null) {
            return;
        }
        Player player = event.getPlayer();
        if (!player.hasPermission("xiangqi.use")) {
            plugin.send(player, "messages.no-permission");
            return;
        }
        if (plugin.games().isPlaying(player)) {
            plugin.send(player, "messages.game.already-in-game");
            return;
        }
        player.openInventory(Menus.joinMenu(plugin, game));
    }
}
