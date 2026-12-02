package com.yunqi.xiangqi;

import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.World;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/** 命令：/xiangqi create|delete|list|stats|reload。 */
public class XiangqiCommand implements CommandExecutor, TabCompleter {

    private static final Pattern NAME = Pattern.compile("^[\\w\\u4e00-\\u9fa5-]{1,16}$");

    private final YunqiXiangqi plugin;

    public XiangqiCommand(YunqiXiangqi plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String sub = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "create" -> {
                if (!(sender instanceof Player player)) {
                    plugin.send(sender, "messages.players-only");
                    return true;
                }
                if (!player.hasPermission("xiangqi.admin")) {
                    plugin.send(player, "messages.no-permission");
                    return true;
                }
                if (args.length < 2) {
                    plugin.send(player, "messages.board.invalid-name");
                    return true;
                }
                String name = args[1];
                if (!NAME.matcher(name).matches()) {
                    plugin.send(player, "messages.board.invalid-name");
                    return true;
                }
                if (plugin.boards().get(name) != null) {
                    plugin.send(player, "messages.board.exists", "%name%", name);
                    return true;
                }
                Location loc = player.getLocation();
                World world = loc.getWorld();
                if (world == null) {
                    return true;
                }
                int cx = loc.getBlockX();
                int cy = loc.getBlockY() - 1;
                int cz = loc.getBlockZ();
                if (plugin.boards().overlaps(world.getName(), cx, cy, cz)) {
                    plugin.send(player, "messages.board.overlapping");
                    return true;
                }
                float yaw = Math.round(loc.getYaw() / 90f) * 90f;
                Board board = new Board(name, world.getName(), cx, cy, cz, yaw);
                board.spawnTable(plugin);
                plugin.boards().add(board);
                plugin.games().getOrCreate(board);
                plugin.send(player, "messages.board.created", "%name%", name);
            }
            case "delete" -> {
                if (!sender.hasPermission("xiangqi.admin")) {
                    plugin.send(sender, "messages.no-permission");
                    return true;
                }
                if (args.length < 2) {
                    plugin.send(sender, "messages.board.not-found", "%name%", "(无名称)");
                    return true;
                }
                Board board = plugin.boards().get(args[1]);
                if (board == null) {
                    plugin.send(sender, "messages.board.not-found", "%name%", args[1]);
                    return true;
                }
                plugin.games().clearFor(board.getName());
                board.destroy(plugin);
                plugin.boards().remove(board.getName());
                plugin.send(sender, "messages.board.deleted", "%name%", board.getName());
            }
            case "list" -> {
                if (plugin.boards().all().isEmpty()) {
                    plugin.send(sender, "messages.board.list-empty");
                    return true;
                }
                plugin.send(sender, "messages.board.list-header",
                        "%amount%", String.valueOf(plugin.boards().all().size()));
                for (Board board : plugin.boards().all()) {
                    Game game = plugin.games().getOrCreate(board);
                    String state;
                    if (game.getState() == Game.State.PLAYING) {
                        state = Text.format(plugin.raw("messages.board.state-playing"),
                                "%players%", seatSummary(game));
                    } else if (!game.getSeatNames().isEmpty()) {
                        state = Text.format(plugin.raw("messages.board.state-waiting"),
                                "%players%", seatSummary(game));
                    } else {
                        state = plugin.raw("messages.board.state-idle");
                    }
                    sender.sendMessage(Text.color(Text.format(plugin.raw("messages.board.list-entry"),
                            "%name%", board.getName(),
                            "%state%", state,
                            "%x%", String.valueOf(board.getCx()),
                            "%y%", String.valueOf(board.getCy()),
                            "%z%", String.valueOf(board.getCz()))));
                }
            }
            case "stats" -> {
                if (!(sender instanceof Player player)) {
                    plugin.send(sender, "messages.players-only");
                    return true;
                }
                if (!player.hasPermission("xiangqi.stats")) {
                    plugin.send(player, "messages.no-permission");
                    return true;
                }
                String target = args.length >= 2 ? args[1] : player.getName();
                UUID uuid = plugin.stats().uuidOf(target);
                if (uuid == null) {
                    if (args.length >= 2) {
                        plugin.send(player, "messages.game.stats-unknown");
                    } else {
                        plugin.send(player, "messages.game.stats-none");
                    }
                    return true;
                }
                plugin.sendStats(player, uuid);
            }
            case "reload" -> {
                if (!sender.hasPermission("xiangqi.admin")) {
                    plugin.send(sender, "messages.no-permission");
                    return true;
                }
                if (plugin.games().hasPlayers()) {
                    plugin.send(sender, "messages.reload-busy");
                    return true;
                }
                plugin.reloadConfig();
                plugin.games().refreshAppearances();
                plugin.games().startTasks();
                plugin.send(sender, "messages.reloaded");
            }
            default -> {
                for (String line : plugin.getConfig().getStringList("messages.help")) {
                    sender.sendMessage(Text.color(line));
                }
            }
        }
        return true;
    }

    private String seatSummary(Game game) {
        List<String> names = game.getSeatNames();
        return names.isEmpty() ? "?" : String.join("&7 vs &e", names);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> completions = new ArrayList<>();
        if (args.length == 1) {
            for (String s : new String[]{"create", "delete", "list", "stats", "reload", "help"}) {
                if (s.startsWith(args[0].toLowerCase(Locale.ROOT))) {
                    completions.add(s);
                }
            }
        } else if (args.length == 2 && args[0].equalsIgnoreCase("delete")) {
            for (String name : plugin.boards().names()) {
                if (name.toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))) {
                    completions.add(name);
                }
            }
        }
        return completions;
    }
}
