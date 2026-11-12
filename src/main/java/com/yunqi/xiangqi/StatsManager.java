package com.yunqi.xiangqi;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.util.UUID;

/**
 * 战绩统计：总胜场 / 当前连胜 / 最高连胜，持久化到 stats.yml。
 */
public class StatsManager {

    private final YunqiXiangqi plugin;
    private final YamlConfiguration stats;
    private final File file;

    public StatsManager(YunqiXiangqi plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "stats.yml");
        if (!file.exists()) {
            try {
                file.getParentFile().mkdirs();
                file.createNewFile();
            } catch (IOException ex) {
                plugin.getLogger().severe("无法创建 stats.yml: " + ex.getMessage());
            }
        }
        this.stats = YamlConfiguration.loadConfiguration(file);
    }

    public synchronized void recordWin(UUID uuid, String name) {
        stats.set(key(uuid, "name"), name);
        stats.set(key(uuid, "wins"), winsOf(uuid) + 1);
        int streak = streakOf(uuid) + 1;
        stats.set(key(uuid, "streak"), streak);
        stats.set(key(uuid, "best"), Math.max(bestOf(uuid), streak));
        save();
    }

    public synchronized void recordLoss(UUID uuid) {
        stats.set(key(uuid, "streak"), 0);
        save();
    }

    public int winsOf(UUID uuid) {
        return stats.getInt(key(uuid, "wins"));
    }

    public int streakOf(UUID uuid) {
        return stats.getInt(key(uuid, "streak"));
    }

    public int bestOf(UUID uuid) {
        return stats.getInt(key(uuid, "best"));
    }

    public String nameOf(UUID uuid) {
        return stats.getString(key(uuid, "name"));
    }

    /** 找不到记录返回 null（命令据此提示）。 */
    public UUID uuidOf(String name) {
        ConfigurationSection root = stats.getConfigurationSection("");
        if (root == null) {
            return null;
        }
        String lower = name.toLowerCase();
        for (String key : root.getKeys(false)) {
            String stored = stats.getString(key + ".name");
            if (stored != null && stored.toLowerCase().equals(lower)) {
                try {
                    return UUID.fromString(key);
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        return null;
    }

    public void sendStats(Player player, UUID uuid) {
        if (uuid == null || winsOf(uuid) <= 0 && streakOf(uuid) <= 0 && bestOf(uuid) <= 0) {
            plugin.send(player, "messages.game.stats-none");
            return;
        }
        plugin.send(player, "messages.game.stats-header", "%player%", nameOf(uuid));
        player.sendMessage(Text.color(Text.format(plugin.raw("messages.game.stats-line"),
                "%wins%", String.valueOf(winsOf(uuid)),
                "%streak%", String.valueOf(streakOf(uuid)),
                "%best%", String.valueOf(bestOf(uuid)))));
    }

    private String key(UUID uuid, String field) {
        return (uuid == null ? "unknown" : uuid.toString()) + "." + field;
    }

    private void save() {
        try {
            stats.save(file);
        } catch (IOException ex) {
            plugin.getLogger().severe("保存 stats.yml 失败: " + ex.getMessage());
        }
    }
}
