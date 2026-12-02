package com.yunqi.xiangqi;

import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 棋盘管理：boards.yml 持久化，负责棋盘实体的加载/销毁与位置查重。
 */
public class BoardManager {

    private final YunqiXiangqi plugin;
    private final Map<String, Board> boards = new LinkedHashMap<>();
    private final File file;
    private final Map<UUID, Map<ChunkPosition, Integer>> chunkReferences = new LinkedHashMap<>();

    record ChunkPosition(int x, int z) {}

    void acquireChunk(World world, ChunkPosition chunk) {
        Map<ChunkPosition, Integer> references = chunkReferences.computeIfAbsent(
                world.getUID(), id -> new LinkedHashMap<>());
        int count = references.getOrDefault(chunk, 0);
        if (count == 0) {
            world.addPluginChunkTicket(chunk.x(), chunk.z(), plugin);
        }
        references.put(chunk, count + 1);
    }

    void releaseChunk(World world, ChunkPosition chunk) {
        Map<ChunkPosition, Integer> references = chunkReferences.get(world.getUID());
        if (references == null) {
            return;
        }
        Integer count = references.get(chunk);
        if (count == null) {
            return;
        }
        if (count == 1) {
            world.removePluginChunkTicket(chunk.x(), chunk.z(), plugin);
            references.remove(chunk);
            if (references.isEmpty()) {
                chunkReferences.remove(world.getUID());
            }
        } else {
            references.put(chunk, count - 1);
        }
    }

    public BoardManager(YunqiXiangqi plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "boards.yml");
        if (!file.exists()) {
            try {
                file.getParentFile().mkdirs();
                file.createNewFile();
            } catch (IOException ex) {
                plugin.getLogger().severe("无法创建 boards.yml: " + ex.getMessage());
            }
        }
    }

    /** 从磁盘加载所有棋盘并生成实体。 */
    public void load() {
        YamlConfiguration config = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection root = config.getConfigurationSection("");
        if (root == null) {
            return;
        }
        for (String name : root.getKeys(false)) {
            String world = config.getString(name + ".world");
            if (world == null) {
                continue;
            }
            Board board = new Board(name, world,
                    config.getInt(name + ".cx"),
                    config.getInt(name + ".cy"),
                    config.getInt(name + ".cz"),
                    (float) config.getDouble(name + ".yaw"));
            boards.put(name, board);
            board.spawnTable(plugin);
        }
    }

    /** 持久化所有棋盘坐标。 */
    public void save() {
        YamlConfiguration config = new YamlConfiguration();
        for (Board board : boards.values()) {
            config.set(board.getName() + ".world", board.getWorldName());
            config.set(board.getName() + ".cx", board.getCx());
            config.set(board.getName() + ".cy", board.getCy());
            config.set(board.getName() + ".cz", board.getCz());
            config.set(board.getName() + ".yaw", (double) board.getYaw());
        }
        try {
            config.save(file);
        } catch (IOException ex) {
            plugin.getLogger().severe("保存 boards.yml 失败: " + ex.getMessage());
        }
    }

    public void add(Board board) {
        boards.put(board.getName(), board);
        save();
    }

    public void remove(String name) {
        boards.remove(name);
        save();
    }

    public Board get(String name) {
        return boards.get(name);
    }

    public Collection<Board> all() {
        return boards.values();
    }

    /** 该 Interaction 属于哪张棋盘。 */
    public Board byInteraction(UUID uuid) {
        for (Board board : boards.values()) {
            if (board.ownsInteraction(uuid)) {
                return board;
            }
        }
        return null;
    }

    /** 与新棋盘中心（同世界）是否区域重叠（含座位留白）。 */
    public boolean overlaps(String worldName, int cx, int cy, int cz) {
        double half = new Board("", worldName, cx, cy, cz, 0).coverageHalfWidth(plugin);
        for (Board board : boards.values()) {
            if (!board.getWorldName().equals(worldName) || Math.abs(board.getCy() - cy) > 1) {
                continue;
            }
            double combinedHalf = half + board.coverageHalfWidth(plugin);
            if (Math.abs((double) board.getCx() - cx) < combinedHalf
                    && Math.abs((double) board.getCz() - cz) < combinedHalf) {
                return true;
            }
        }
        return false;
    }

    /** 当前配置下的棋盘外接正方形边宽（静态用）。 */
    public static double widthOf(YunqiXiangqi plugin) {
        double spacing = plugin.getConfig().getDouble("table.spacing", 0.45);
        if (spacing <= 0.1) {
            spacing = 0.45;
        }
        double margin = plugin.getConfig().getDouble("table.margin", 0.25);
        if (margin < 0.05) {
            margin = 0.25;
        }
        double widthX = 8 * spacing + 2 * margin;
        double lengthZ = 9 * spacing + 2 * margin;
        return Math.max(widthX, lengthZ);
    }

    /** 卸载时销毁所有棋盘实体。 */
    public void destroyAll() {
        for (Board board : boards.values()) {
            board.destroy(plugin);
        }
    }

    /** 重载配置后重建所有棋盘外观。 */
    public void respawnAll() {
        for (Board board : boards.values()) {
            board.spawnTable(plugin);
        }
    }

    public List<String> names() {
        return new ArrayList<>(boards.keySet());
    }
}
