package com.yunqi.xiangqi;

import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

/** 玩家退出服务器：对局中判负，等待期清座。 */
public class QuitListener implements Listener {

    private final YunqiXiangqi plugin;

    public QuitListener(YunqiXiangqi plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Game game = plugin.games().gameOf(event.getPlayer());
        if (game != null) {
            game.handleQuit(event.getPlayer());
        }
    }
}
