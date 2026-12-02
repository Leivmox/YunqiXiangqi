package com.yunqi.xiangqi;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 对局管理：每张棋盘一个 Game；每刻驱动 tick 与定期落盘（重启恢复残局棋子）。
 */
public class GameManager {

    private final YunqiXiangqi plugin;
    private final Map<String, Game> games = new LinkedHashMap<>();
    private final File file;
    private BukkitTask tickTask;
    private BukkitTask saveTask;
    private Map<String, List<String>> savedSnapshot;

    public GameManager(YunqiXiangqi plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "games.yml");
        if (!file.exists()) {
            try {
                file.getParentFile().mkdirs();
                file.createNewFile();
            } catch (IOException ex) {
                plugin.getLogger().severe("无法创建 games.yml: " + ex.getMessage());
            }
        }
    }

    /** 加载 games.yml：为每张棋盘建对局并恢复残局棋子。 */
    public void load() {
        YamlConfiguration config = YamlConfiguration.loadConfiguration(file);
        for (Board board : plugin.boards().all()) {
            Game game = new Game(plugin, board);
            games.put(board.getName(), game);
            List<int[]> pieces = new ArrayList<>();
            List<String> raw = config.getStringList(board.getName() + ".pieces");
            for (String line : raw) {
                String[] parts = line.split(",");
                if (parts.length != 4) {
                    continue;
                }
                try {
                    pieces.add(new int[]{
                            Integer.parseInt(parts[0]),
                            Integer.parseInt(parts[1]),
                            Integer.parseInt(parts[2]),
                            Integer.parseInt(parts[3])});
                } catch (NumberFormatException ignored) {
                }
            }
            if (!pieces.isEmpty()) {
                game.restorePieces(pieces);
            }
        }
    }

    /** 保存所有盘面棋子（对局状态不保存：重启后棋子恢复显示，对局重新开始）。 */
    public void save() {
        Map<String, List<String>> snapshot = new LinkedHashMap<>();
        for (Game game : games.values()) {
            List<String> lines = new ArrayList<>();
            for (int[] p : game.pieceSnapshot()) {
                lines.add(p[0] + "," + p[1] + "," + p[2] + "," + p[3]);
            }
            snapshot.put(game.getBoard().getName(), lines);
        }
        if (snapshot.equals(savedSnapshot)) {
            return;
        }
        YamlConfiguration config = new YamlConfiguration();
        snapshot.forEach((name, lines) -> config.set(name + ".pieces", lines));
        try {
            config.save(file);
            savedSnapshot = snapshot;
        } catch (IOException ex) {
            plugin.getLogger().severe("保存 games.yml 失败: " + ex.getMessage());
        }
    }

    /** 拿到棋盘对应对局（无则新建）。 */
    public Game getOrCreate(Board board) {
        return games.computeIfAbsent(board.getName(), k -> new Game(plugin, board));
    }

    /** 该座位盔甲架属于哪个对局。 */
    public Game bySeat(ArmorStand stand) {
        for (Game game : games.values()) {
            if (game.ownsSeat(stand)) {
                return game;
            }
        }
        return null;
    }

    /** 该 Interaction 属于哪个对局。 */
    public Game byInteraction(UUID uuid) {
        for (Game game : games.values()) {
            if (game.getBoard().ownsInteraction(uuid)) {
                return game;
            }
        }
        return null;
    }

    /** 玩家所在对局；未在局返回 null。 */
    public Game gameOf(Player player) {
        for (Game game : games.values()) {
            if (game.isSeated(player)) {
                return game;
            }
        }
        return null;
    }

    /** 玩家是否在对局中（含等待期）。 */
    public boolean isPlaying(Player player) {
        return gameOf(player) != null;
    }

    public boolean isCurrent(Game game) {
        return games.get(game.getBoard().getName()) == game;
    }

    public boolean hasPlayers() {
        return games.values().stream().anyMatch(Game::hasPlayers);
    }

    public void refreshAppearances() {
        for (Board board : plugin.boards().all()) {
            getOrCreate(board).refreshAppearance();
        }
    }

    public void startTasks() {
        stopTasks();
        tickTask = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tickAll, 1L, 1L);
        long saveSeconds = Math.max(5, plugin.getConfig().getLong("game.save-interval-seconds", 10));
        saveTask = plugin.getServer().getScheduler().runTaskTimer(plugin, this::save, saveSeconds * 20L, saveSeconds * 20L);
    }

    public void stopTasks() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        if (saveTask != null) {
            saveTask.cancel();
            saveTask = null;
        }
    }

    private void tickAll() {
        // 清座只修改 Game 内部状态，不修改 games 集合。
        for (Game game : games.values()) {
            game.tick();
        }
    }

    /** 棋盘删除时清理对应对局并从 games.yml 移除。 */
    public void clearFor(String boardName) {
        Game game = games.remove(boardName);
        if (game != null) {
            game.voidGame();
        }
        save();
    }

    public void shutdown() {
        stopTasks();
        // 先存盘再清场（voidGame 会清空盘面，顺序不能反）
        save();
        // 热卸载（PlugManX）清理：移除棋子/光标/幽灵/座位实体并关闭菜单，
        // 玩家随座位盔甲架销毁自动下座；不做胜负结算、不发播报
        for (Game game : games.values()) {
            game.voidGame();
        }
    }
}
