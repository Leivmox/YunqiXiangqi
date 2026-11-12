package com.yunqi.xiangqi;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.UUID;

/**
 * 云栖象棋主类：配置装载、管理器初始化、监听器与命令注册。
 */
public class YunqiXiangqi extends JavaPlugin {

    private BoardManager boards;
    private GameManager games;
    private StatsManager stats;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        boards = new BoardManager(this);
        stats = new StatsManager(this);
        games = new GameManager(this);

        boards.load();
        games.load();
        games.startTasks();

        getServer().getPluginManager().registerEvents(new BoardListener(this), this);
        getServer().getPluginManager().registerEvents(new VehicleListener(this), this);
        getServer().getPluginManager().registerEvents(new MenuListener(this), this);
        getServer().getPluginManager().registerEvents(new QuitListener(this), this);

        XiangqiCommand command = new XiangqiCommand(this);
        getCommand("xiangqi").setExecutor(command);
        getCommand("xiangqi").setTabCompleter(command);

        getLogger().info("云栖象棋已启用：共加载 " + boards.all().size() + " 张棋盘。");
    }

    @Override
    public void onDisable() {
        if (games != null) {
            games.shutdown();
        }
        if (boards != null) {
            boards.save();
            boards.destroyAll();
        }
    }

    public BoardManager boards() {
        return boards;
    }

    public GameManager games() {
        return games;
    }

    public StatsManager stats() {
        return stats;
    }

    /** 读取配置字符串（空路径返回空串）。 */
    public String raw(String path) {
        String v = getConfig().getString(path, "");
        return v != null ? v : "";
    }

    /** 带前缀发送消息（带占位符替换）。 */
    public void send(CommandSender sender, String path, String... kv) {
        String v = raw(path);
        if (v.isEmpty()) {
            return;
        }
        sender.sendMessage(Text.color(Text.format(raw("prefix") + v, kv)));
    }

    /** 发送玩家战绩（胜局播报用）。 */
    public void sendStats(Player player, UUID uuid) {
        stats.sendStats(player, uuid);
    }
}
