package com.yunqi.xiangqi;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.NamespacedKey;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 一块棋盘上的对局：座位、光标、幽灵棋子、输入处理与胜负结算。
 * 输入机制与 YunqiRenju 相同：玩家坐在 marker 盔甲架上，
 * WASD / 空格 / Ctrl 的按键状态通过 Player#getCurrentInput 每刻读取。
 *
 * <p>光标模式：WASD 移动 ↓ 箭头光标，空格选中己方棋子；
 * 幽灵模式：WASD 移动玻璃幽灵棋子（原棋子原地高亮），空格尝试落子
 * （非法则幽灵闪两下红，无其他提示），Ctrl 取消回到光标模式。</p>
 */
public class Game {

    public enum State {WAITING, PLAYING}

    public enum Result {CHECKMATE, STALEMATE, TIMEOUT, SURRENDER, QUIT}

    /** 一枚棋子的显示实体：方块 + 顶面平铺悬浮字（粗体开启时为双层，见 spawnPieceText）。 */
    private static class PieceView {
        final BlockDisplay block;
        final TextDisplay[] texts;

        PieceView(BlockDisplay block, TextDisplay[] texts) {
            this.block = block;
            this.texts = texts;
        }

        void remove() {
            if (block != null && block.isValid()) {
                block.remove();
            }
            if (texts != null) {
                for (TextDisplay t : texts) {
                    if (t != null && t.isValid()) {
                        t.remove();
                    }
                }
            }
        }
    }

    private final YunqiXiangqi plugin;
    private final Board board;

    private State state = State.WAITING;
    private boolean disposed;

    private final Map<Side, UUID> players = new EnumMap<>(Side.class);
    private final Map<Side, String> playerNames = new EnumMap<>(Side.class);
    private final Map<Side, ArmorStand> seats = new EnumMap<>(Side.class);
    /** 已主动离座、正在确认认输菜单中的玩家。 */
    private final Set<UUID> confirmedExit = new HashSet<>();

    private Piece[][] grid;
    private final PieceView[][] view = new PieceView[Board.ROWS][Board.COLS];
    /** 被吃棋子展示（按吃子方归类，依次摆在其一侧外扩的两排上）。 */
    private final Map<Side, List<PieceView>> capturedViews = new EnumMap<>(Side.class);
    private Side current;

    /** 各方光标位置（跨回合保留），初始停在己方主帅位。 */
    private final Map<Side, int[]> cursorPos = new EnumMap<>(Side.class);
    /** ↓ 玻璃方块光标（当前执子方，随 WASD 移动）。 */
    private BlockDisplay cursor;
    /** 当前选中的己方棋子（幽灵模式中），{row, col}。 */
    private int[] selected;
    /** 幽灵棋子所在棋位。 */
    private int[] ghostPos;
    private BlockDisplay ghostBlock;
    private TextDisplay[] ghostTexts;
    /** 选中期间被临时换掉的棋子原材质（还原用）。 */
    private Material selectedMaterial;

    private long lastMoveAt;
    private long lastPlaceAt;
    private long lastCancelAt;
    private long deadline;
    private long lastBarAt;
    private long rematchAt;
    private long lastRemindAt;
    private final Map<Side, Long> seatGrace = new EnumMap<>(Side.class);
    private long lastForceMenuAt;

    Game(YunqiXiangqi plugin, Board board) {
        this.plugin = plugin;
        this.board = board;
        for (Side side : Side.values()) {
            cursorPos.put(side, new int[]{side == Side.RED ? 9 : 0, 4});
            capturedViews.put(side, new ArrayList<>());
        }
    }

    public Board getBoard() {
        return board;
    }

    public State getState() {
        return state;
    }

    public boolean ownsSeat(ArmorStand stand) {
        return seats.containsValue(stand);
    }

    public boolean isSeated(Player player) {
        return players.containsValue(player.getUniqueId());
    }

    /** 玩家执何色；未入座返回 null。 */
    public Side colorOf(Player player) {
        for (Map.Entry<Side, UUID> e : players.entrySet()) {
            if (e.getValue().equals(player.getUniqueId())) {
                return e.getKey();
            }
        }
        return null;
    }

    /** 该侧座位玩家名（悬浮字/菜单占用提示用）。 */
    public String getSeatName(Side side) {
        return playerNames.get(side);
    }

    /** 当前已入座玩家名列表（list 命令用）。 */
    public List<String> getSeatNames() {
        List<String> names = new ArrayList<>();
        for (Side side : Side.values()) {
            String name = playerNames.get(side);
            if (name != null) {
                names.add(name);
            }
        }
        return names;
    }

    public boolean isConfirmedExit(UUID uuid) {
        return confirmedExit.contains(uuid);
    }

    public void setConfirmedExit(UUID uuid, boolean confirmed) {
        if (confirmed) {
            confirmedExit.add(uuid);
        } else {
            confirmedExit.remove(uuid);
        }
    }

    // ==================== 入座 / 开局 ====================

    /** 加入某一方并自动入座；双方就位后自动开局。 */
    public void join(Player player, Side side) {
        if (disposed || plugin.boards().get(board.getName()) != board
                || !plugin.games().isCurrent(this)) {
            plugin.send(player, "messages.game.board-unavailable");
            return;
        }
        if (!player.isOnline()) {
            return;
        }
        Game other = plugin.games().gameOf(player);
        if (other != null && other != this) {
            plugin.send(player, "messages.game.already-in-game");
            return;
        }
        if (isSeated(player)) {
            plugin.send(player, "messages.game.already-in-game");
            return;
        }
        if (state == State.PLAYING || players.size() >= 2) {
            plugin.send(player, "messages.game.already-in-game");
            return;
        }
        if (players.containsKey(side)) {
            plugin.send(player, "messages.game.seat-taken", "%player%", playerNames.getOrDefault(side, "?"));
            return;
        }
        players.put(side, player.getUniqueId());
        playerNames.put(side, player.getName());
        seatPlayer(player, side);
        playSound(plugin.raw("sounds.join"));
        plugin.send(player, "messages.game.joined", "%color%", side.display(plugin));
        if (players.size() == 2) {
            startGame();
        } else {
            updateHologram();
        }
    }

    private void startGame() {
        clearPieces();
        grid = Rules.initialPosition();
        for (int r = 0; r < Board.ROWS; r++) {
            for (int c = 0; c < Board.COLS; c++) {
                if (grid[r][c] != null) {
                    spawnPiece(r, c, grid[r][c]);
                }
            }
        }
        for (Side side : Side.values()) {
            cursorPos.put(side, new int[]{side == Side.RED ? 9 : 0, 4});
        }
        state = State.PLAYING;
        confirmedExit.clear();
        rematchAt = 0L;
        sendBoth("messages.game.game-start",
                "%red%", playerNames.getOrDefault(Side.RED, "?"),
                "%black%", playerNames.getOrDefault(Side.BLACK, "?"));
        sendBoth("messages.game.controls");
        Side first = plugin.raw("game.first-color").equalsIgnoreCase("BLACK") ? Side.BLACK : Side.RED;
        beginTurn(first);
    }

    private void beginTurn(Side side) {
        current = side;
        clearGhost(); // 兜底：清残留幽灵/选中状态
        long seconds = plugin.getConfig().getLong("game.turn-seconds", 300);
        deadline = seconds > 0 ? System.currentTimeMillis() + seconds * 1000L : -1L;
        lastBarAt = 0L;
        Player player = playerOf(side);
        if (player != null) {
            playSound(plugin.raw("sounds.turn"));
        }
        if (deadline <= 0) {
            sendTurnBars("∞");
        }
        spawnCursor();
        updateHologram();
    }

    private void sendTurnBars(String seconds) {
        Player current = playerOf(this.current);
        Player other = playerOf(this.current.other());
        if (current != null) {
            current.sendActionBar(Text.color(Text.format(plugin.raw("messages.game.your-turn-bar"),
                    "%color%", this.current.display(plugin), "%seconds%", seconds)));
        }
        if (other != null) {
            other.sendActionBar(Text.color(Text.format(plugin.raw("messages.game.opponent-turn-bar"),
                    "%player%", playerNames.getOrDefault(this.current, "?"),
                    "%color%", this.current.display(plugin), "%seconds%", seconds)));
        }
    }

    // ==================== 座位 ====================

    private void seatPlayer(Player player, Side side) {
        Location loc = board.seatLocation(plugin, side);
        player.teleport(loc);
        spawnSeat(side);
        ensureSeated(player, side);
    }

    private void spawnSeat(Side side) {
        ArmorStand old = seats.get(side);
        if (old != null && old.isValid()) {
            old.remove();
        }
        World world = board.world();
        if (world == null) {
            return;
        }
        Location loc = board.seatLocation(plugin, side);
        ArmorStand stand = world.spawn(loc, ArmorStand.class, s -> {
            s.setMarker(true);
            s.setInvisible(true);
            s.setPersistent(false);
            s.setGravity(false);
            s.setInvulnerable(true);
            s.setSilent(true);
        });
        seats.put(side, stand);
    }

    private void ensureSeated(Player player, Side side) {
        ArmorStand seat = seats.get(side);
        if (seat == null || !seat.isValid()) {
            spawnSeat(side);
            seat = seats.get(side);
        }
        if (seat == null) {
            return;
        }
        if (!seat.getPassengers().contains(player)) {
            seat.addPassenger(player);
        }
    }

    /** 对局中主动离座后选择"继续对局"：回到座位。 */
    public void stay(Player player) {
        Side side = colorOf(player);
        confirmedExit.remove(player.getUniqueId());
        if (side == null) {
            return;
        }
        ensureSeated(player, side);
        plugin.send(player, "messages.game.stay");
    }

    /** 等待期离座（非对局中）：释放该侧座位。 */
    public void idleLeave(Player player) {
        Side side = colorOf(player);
        confirmedExit.remove(player.getUniqueId());
        if (side != null) {
            clearSeat(side);
            plugin.send(player, "messages.game.left");
        }
    }

    /** 认输离座（对局中经确认菜单）。 */
    public void surrender(Player player) {
        Side side = colorOf(player);
        confirmedExit.remove(player.getUniqueId());
        if (side == null) {
            return;
        }
        if (state == State.PLAYING) {
            endGame(side.other(), Result.SURRENDER);
        } else {
            clearSeat(side);
            plugin.send(player, "messages.game.left");
        }
    }

    /** 玩家退出游戏服务器。 */
    public void handleQuit(Player player) {
        Side side = colorOf(player);
        confirmedExit.remove(player.getUniqueId());
        if (side == null) {
            return;
        }
        if (state == State.PLAYING) {
            endGame(side.other(), Result.QUIT);
        } else {
            clearSeat(side);
        }
    }

    private void clearSeat(Side side) {
        UUID uuid = players.remove(side);
        if (uuid != null) {
            confirmedExit.remove(uuid);
        }
        playerNames.remove(side);
        ArmorStand seat = seats.remove(side);
        if (seat != null && seat.isValid()) {
            seat.remove();
        }
        updateHologram();
    }

    private Player playerOf(Side side) {
        UUID uuid = players.get(side);
        return uuid == null ? null : Bukkit.getPlayer(uuid);
    }

    private void checkSeats() {
        for (Side side : Side.values()) {
            UUID uuid = players.get(side);
            if (uuid == null) {
                continue;
            }
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) {
                // 掉线：对局中判负，等待期直接清座
                if (state == State.PLAYING) {
                    endGame(side.other(), Result.QUIT);
                } else {
                    players.remove(side);
                    playerNames.remove(side);
                    ArmorStand seat = seats.remove(side);
                    if (seat != null && seat.isValid()) {
                        seat.remove();
                    }
                    updateHologram();
                }
                return;
            }
            if (confirmedExit.contains(uuid)) {
                // 正在认输确认菜单中：不强制拉回，菜单关掉后重新弹出
                if (player.getOpenInventory().getType() == InventoryType.CRAFTING
                        && System.currentTimeMillis() - lastForceMenuAt >= 2000) {
                    lastForceMenuAt = System.currentTimeMillis();
                    player.openInventory(Menus.confirmMenu(plugin, this));
                }
                continue;
            }
            ArmorStand seat = seats.get(side);
            if (seat == null || !seat.isValid() || !seat.getPassengers().contains(player)) {
                Long grace = seatGrace.get(side);
                long now = System.currentTimeMillis();
                if (grace == null || now - grace >= 3000) {
                    seatGrace.put(side, now);
                    player.teleport(board.seatLocation(plugin, side));
                    ensureSeated(player, side);
                    plugin.send(player, "messages.game.seat-teleport-back");
                } else {
                    ensureSeated(player, side);
                }
            }
        }
    }

    // ==================== 棋子 / 光标 / 幽灵显示 ====================

    private double pieceWidth() {
        double v = plugin.getConfig().getDouble("piece.width", 0.34);
        return (v >= 0.05 && v <= 1.0) ? v : 0.34;
    }

    private double pieceHeight() {
        double v = plugin.getConfig().getDouble("piece.height", 0.055);
        return (v >= 0.02 && v <= 0.5) ? v : 0.055;
    }

    private double pieceHover() {
        double v = plugin.getConfig().getDouble("piece.hover", 0.07);
        return (v >= 0.0 && v <= 1.0) ? v : 0.07;
    }

    private double textHover() {
        double v = plugin.getConfig().getDouble("text.hover", 0.02);
        return (v >= 0.0 && v <= 0.5) ? v : 0.02;
    }

    private double ghostExtra() {
        double v = plugin.getConfig().getDouble("ghost.extra-height", 0.025);
        return (v >= 0.0 && v <= 0.3) ? v : 0.025;
    }

    /** 光标离地高度：与幽灵棋子同底（棋子浮起高度）。 */
    private double cursorHover() {
        double v = plugin.getConfig().getDouble("cursor.hover", 0.04);
        return (v >= 0.0 && v <= 3.0) ? v : 0.04;
    }

    private double cursorWidth() {
        double v = plugin.getConfig().getDouble("cursor.width", 0.2);
        return (v >= 0.05 && v <= 1.0) ? v : 0.2;
    }

    /** 光标高度：与幽灵棋子同高（棋子高度 + 幽灵加高）。 */
    private double cursorHeight() {
        double v = plugin.getConfig().getDouble("cursor.height", 0.08);
        return (v >= 0.02 && v <= 0.5) ? v : 0.08;
    }

    private void spawnPiece(int row, int col, Piece piece) {
        Location loc = board.pointLocation(plugin, row, col, pieceHover());
        BlockDisplay block = board.spawnBlockBox(loc, board.pieceMaterial(plugin, piece.side()), pieceWidth(), pieceHeight());
        TextDisplay[] texts = spawnPieceText(row, col, piece.side(), piece.type().display(plugin, piece.side()),
                pieceHover() + pieceHeight() + textHover());
        view[row][col] = new PieceView(block, texts);
    }

    /** 棋子/幽灵顶面的平铺悬浮字（己方棋子的字朝己方可读）。 */
    /** 棋子顶面的平铺悬浮字（己方的字朝己方可读）。 */
    private TextDisplay[] spawnPieceText(int row, int col, Side side, String content, double topHover) {
        String color = plugin.raw(side == Side.RED ? "text.color-red" : "text.color-black");
        Location loc = board.pieceTextLocation(plugin, row, col, side, topHover);
        return new TextDisplay[]{board.spawnFlatText(loc, Text.color(color + content), (float) board.textScale(plugin))};
    }

    private void clearPieces() {
        for (int r = 0; r < Board.ROWS; r++) {
            for (int c = 0; c < Board.COLS; c++) {
                if (view[r][c] != null) {
                    view[r][c].remove();
                    view[r][c] = null;
                }
            }
        }
        clearCaptured();
    }

    /** 清空双方被吃棋子展示。 */
    private void clearCaptured() {
        for (List<PieceView> list : capturedViews.values()) {
            for (PieceView pv : list) {
                pv.remove();
            }
            list.clear();
        }
    }

    private void spawnCursor() {
        removeCursor();
        if (state != State.PLAYING) {
            return;
        }
        int[] pos = cursorPos.get(current);
        Location loc = board.pointLocation(plugin, pos[0], pos[1], cursorHover());
        cursor = board.spawnBlockBox(loc, board.cursorMaterial(plugin), cursorWidth(), cursorHeight());
    }

    private void removeCursor() {
        if (cursor != null) {
            if (cursor.isValid()) {
                cursor.remove();
            }
            cursor = null;
        }
    }

    /** 选中 (row,col)：原棋子原地高亮（发光描边/微调材质），在其上生成玻璃幽灵棋子。 */
    private void selectPiece(int row, int col) {
        selected = new int[]{row, col};
        ghostPos = new int[]{row, col};
        PieceView pv = view[row][col];
        if (pv != null && pv.block != null) {
            if (plugin.getConfig().getBoolean("piece.selected-glow", true)) {
                pv.block.setGlowing(true);
            }
            String swap = plugin.getConfig().getString("piece.selected-material", "");
            if (swap != null && !swap.trim().isEmpty()) {
                Material m = Material.matchMaterial(swap.trim());
                if (m != null && m.isBlock()) {
                    selectedMaterial = pv.block.getBlock().getMaterial();
                    pv.block.setBlock(m.createBlockData());
                }
            }
        }
        removeCursor();
        spawnGhost();
        Player player = playerOf(current);
        if (player != null) {
            playSound(plugin.raw("sounds.select"));
        }
    }

    /** 恢复原棋子外观（取消/落子后）。 */
    private void restoreSelectedPiece() {
        if (selected == null) {
            return;
        }
        PieceView pv = view[selected[0]][selected[1]];
        if (pv != null && pv.block != null) {
            pv.block.setGlowing(false);
            if (selectedMaterial != null) {
                pv.block.setBlock(selectedMaterial.createBlockData());
            }
        }
        selectedMaterial = null;
    }

    private void spawnGhost() {
        removeGhost();
        Piece piece = grid[selected[0]][selected[1]];
        Location loc = board.pointLocation(plugin, selected[0], selected[1], pieceHover());
        ghostBlock = board.spawnBlockBox(loc, board.ghostMaterial(plugin),
                pieceWidth(), pieceHeight() + ghostExtra());
        ghostTexts = spawnPieceText(selected[0], selected[1], current,
                piece.type().display(plugin, current),
                pieceHover() + pieceHeight() + ghostExtra() + textHover());
        ghostPos = new int[]{selected[0], selected[1]};
    }

    private void removeGhost() {
        if (ghostBlock != null) {
            if (ghostBlock.isValid()) {
                ghostBlock.remove();
            }
            ghostBlock = null;
        }
        if (ghostTexts != null) {
            for (TextDisplay t : ghostTexts) {
                if (t != null && t.isValid()) {
                    t.remove();
                }
            }
            ghostTexts = null;
        }
        ghostPos = null;
    }

    /** 清除幽灵与选中状态（原棋子外观还原）。 */
    private void clearGhost() {
        removeGhost();
        restoreSelectedPiece();
        selected = null;
    }

    /** 取消选择（Ctrl）：移除幽灵，↓ 光标回到原选中棋子上。 */
    private void cancelSelection() {
        removeGhost();
        restoreSelectedPiece();
        if (selected != null) {
            cursorPos.get(current)[0] = selected[0];
            cursorPos.get(current)[1] = selected[1];
        }
        selected = null;
        spawnCursor();
    }

    /** 幽灵棋子移动到 (row,col)：仅移动显示，落子合法性在确认时校验。 */
    private void moveGhostTo(int row, int col) {
        ghostPos[0] = row;
        ghostPos[1] = col;
        if (ghostBlock != null && ghostBlock.isValid()) {
            ghostBlock.teleport(board.pointLocation(plugin, row, col, pieceHover()));
        }
        if (ghostTexts != null) {
            Location loc = board.pieceTextLocation(plugin, row, col, current,
                    pieceHover() + pieceHeight() + ghostExtra() + textHover());
            for (TextDisplay t : ghostTexts) {
                if (t != null && t.isValid()) {
                    t.teleport(loc);
                }
            }
        }
    }

    /** 非法落点：幽灵棋子闪两下红，播放哼哼声，无其他提示。 */
    private void flashGhost() {
        playSound(plugin.raw("sounds.invalid"));
        if (ghostBlock == null || !ghostBlock.isValid()) {
            return;
        }
        Material red = board.ghostFlashMaterial(plugin);
        Material glass = board.ghostMaterial(plugin);
        BlockDisplay block = ghostBlock;
        block.setBlock(red.createBlockData());
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (block.isValid()) {
                block.setBlock(glass.createBlockData());
            }
        }, 4L);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (block.isValid()) {
                block.setBlock(red.createBlockData());
            }
        }, 8L);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (block.isValid()) {
                block.setBlock(glass.createBlockData());
            }
        }, 12L);
    }

    // ==================== 落子 ====================

    /** 空格确认：合法则走子（吃子先移除被吃棋子），非法则幽灵闪红两下。 */
    private void tryConfirmMove() {
        if (state != State.PLAYING || selected == null || ghostPos == null) {
            return;
        }
        // 空格只负责选中/落子，不负责取消：光标仍在原选中棋位上时按空格视为无操作
        if (ghostPos[0] == selected[0] && ghostPos[1] == selected[1]) {
            return;
        }
        int fr = selected[0];
        int fc = selected[1];
        int tr = ghostPos[0];
        int tc = ghostPos[1];
        if (!Rules.isLegal(grid, fr, fc, tr, tc)) {
            flashGhost();
            return;
        }
        Piece mover = grid[fr][fc];
        Piece captured = grid[tr][tc];
        PieceView moverView = view[fr][fc];
        // 吃子：被吃棋子移到吃子方一侧的展示排（不消失）
        if (captured != null) {
            PieceView capturedView = view[tr][tc];
            if (capturedView != null) {
                capturePiece(capturedView, captured, current);
            }
            view[tr][tc] = null;
        }
        // 逻辑落子
        grid[tr][tc] = mover;
        grid[fr][fc] = null;
        // 清幽灵并还原原棋子外观（此时 view[fr][fc] 仍是原引用）
        removeGhost();
        restoreSelectedPiece();
        selected = null;
        view[fr][fc] = null;
        view[tr][tc] = moverView;
        // 走子显示
        if (moverView != null) {
            if (moverView.block != null && moverView.block.isValid()) {
                moverView.block.teleport(board.pointLocation(plugin, tr, tc, pieceHover()));
            }
            if (moverView.texts != null) {
                Location textLoc = board.pieceTextLocation(plugin, tr, tc, mover.side(),
                        pieceHover() + pieceHeight() + textHover());
                for (TextDisplay t : moverView.texts) {
                    if (t != null && t.isValid()) {
                        t.teleport(textLoc);
                    }
                }
            }
        }
        // 声音：吃子用"进完最后一口"的音效
        Location spot = board.pointLocation(plugin, tr, tc, 0);
        World world = spot.getWorld();
        org.bukkit.Sound moveSound = resolveSound(plugin.raw(captured != null ? "sounds.capture" : "sounds.move"));
        if (world != null && moveSound != null) {
            world.playSound(spot, moveSound, 1f, 1f);
        }
        Player moverPlayer = playerOf(current);
        if (moverPlayer != null) {
            moverPlayer.swingMainHand();
        }
        // 胜负与将军
        Side opponent = current.other();
        boolean check = Rules.inCheck(grid, opponent);
        if (!Rules.hasAnyLegalMove(grid, opponent)) {
            endGame(current, check ? Result.CHECKMATE : Result.STALEMATE);
            return;
        }
        if (check) {
            Player victim = playerOf(opponent);
            if (victim != null) {
                victim.sendActionBar(Text.color(plugin.raw("messages.game.checked-bar")));
                playSound(plugin.raw("sounds.check"));
            }
            if (moverPlayer != null) {
                moverPlayer.sendActionBar(Text.color(Text.format(plugin.raw("messages.game.checking-bar"),
                        "%player%", playerNames.getOrDefault(opponent, "?"))));
                playSound(plugin.raw("sounds.check"));
            }
        }
        beginTurn(opponent);
    }

    // ==================== 被吃棋子展示 ====================

    /** 吃子方一侧的被吃棋子列表。 */
    private List<PieceView> capturedOf(Side capturer) {
        return capturedViews.get(capturer);
    }

    /**
     * 被吃棋子展示位（阵亡区）：吃子方棋盘右侧外扩的列，与棋盘同间距。
     * 首列与本方最右边的"车"（本方底线角位）对齐，从下往上最多 6 格，
     * 满了向右一列重新从下往上，最多 3 列（3×6=18 格）。
     * 红方在 col 9/10/11（row 9→4），黑方在 col -1/-2/-3（row 0→5）；
     * 光标/幽灵的移动范围钳制在棋盘行列内，不会进入阵亡区。
     */
    private int[] capturedSlot(Side capturer, int index) {
        int line = index / 6;
        int rowOff = index % 6;
        if (capturer == Side.RED) {
            return new int[]{Board.ROWS - 1 - rowOff, Board.COLS + line};
        }
        return new int[]{rowOff, -1 - line};
    }

    /** 被吃棋子移到吃子方一侧的下一个展示位（移动原实体，保留棋子外观）。 */
    private void capturePiece(PieceView pv, Piece piece, Side capturer) {
        int[] rc = capturedSlot(capturer, capturedOf(capturer).size());
        capturedOf(capturer).add(pv);
        if (pv.block != null && pv.block.isValid()) {
            pv.block.teleport(board.pointLocation(plugin, rc[0], rc[1], pieceHover()));
        }
        if (pv.texts != null) {
            Location loc = board.pieceTextLocation(plugin, rc[0], rc[1], capturer,
                    pieceHover() + pieceHeight() + textHover());
            for (TextDisplay t : pv.texts) {
                if (t != null && t.isValid()) {
                    t.teleport(loc);
                }
            }
        }
    }

    /** 被吃棋子的展示字：保留原棋子配色，字面朝吃子方可读。 */
    private TextDisplay[] spawnCapturedText(int row, int col, Piece piece, Side reader, double topHover) {
        String color = plugin.raw(piece.side() == Side.RED ? "text.color-red" : "text.color-black");
        Location loc = board.pieceTextLocation(plugin, row, col, reader, topHover);
        return new TextDisplay[]{board.spawnFlatText(loc,
                Text.color(color + piece.type().display(plugin, piece.side())), (float) board.textScale(plugin))};
    }

    /** 在吃子方一侧的下一个展示位生成被吃棋子（存档恢复用）。 */
    private void spawnCapturedView(Piece piece) {
        Side capturer = piece.side().other();
        int[] rc = capturedSlot(capturer, capturedOf(capturer).size());
        Location loc = board.pointLocation(plugin, rc[0], rc[1], pieceHover());
        BlockDisplay block = board.spawnBlockBox(loc, board.pieceMaterial(plugin, piece.side()),
                pieceWidth(), pieceHeight());
        TextDisplay[] texts = spawnCapturedText(rc[0], rc[1], piece, capturer,
                pieceHover() + pieceHeight() + textHover());
        capturedOf(capturer).add(new PieceView(block, texts));
    }

    /** 重建被吃棋子展示：初始局面减去盘面剩余即被吃集合（顺序按初始摆位，吃子先后不可考）。 */
    private void rebuildCaptured() {
        List<Piece> pool = new ArrayList<>();
        Piece[][] init = Rules.initialPosition();
        for (int r = 0; r < Board.ROWS; r++) {
            for (int c = 0; c < Board.COLS; c++) {
                if (init[r][c] != null) {
                    pool.add(init[r][c]);
                }
            }
        }
        if (grid != null) {
            for (int r = 0; r < Board.ROWS; r++) {
                for (int c = 0; c < Board.COLS; c++) {
                    Piece p = grid[r][c];
                    if (p == null) {
                        continue;
                    }
                    for (int i = 0; i < pool.size(); i++) {
                        Piece t = pool.get(i);
                        if (t.side() == p.side() && t.type() == p.type()) {
                            pool.remove(i);
                            break;
                        }
                    }
                }
            }
        }
        for (Piece p : pool) {
            spawnCapturedView(p);
        }
    }

    // ==================== 输入 ====================

    /** 每刻调用：离座兜底、重赛倒计时、走棋倒计时与当前玩家的键盘输入。 */
    public void tick() {
        if (disposed || (players.isEmpty() && state == State.WAITING && rematchAt == 0L)) {
            return;
        }
        checkSeats();
        if (state == State.WAITING) {
            if (rematchAt > 0) {
                tickRematch();
            }
            return;
        }
        long now = System.currentTimeMillis();
        if (deadline > 0) {
            long remain = deadline - now;
            if (remain <= 0) {
                endGame(current.other(), Result.TIMEOUT);
                return;
            }
            if (now - lastBarAt >= 1000) {
                lastBarAt = now;
                sendTurnBars(String.valueOf((remain + 999) / 1000));
            }
        }
        Player player = playerOf(current);
        if (player == null || !player.isOnline()) {
            return;
        }
        if (confirmedExit.contains(player.getUniqueId())) {
            return; // 认输确认菜单中不接收棋盘输入
        }
        if (player.getOpenInventory().getType() != InventoryType.CRAFTING) {
            return; // 打开其他 GUI 时忽略按键，避免误操作
        }
        handleInput(player, player.getCurrentInput(), now);
    }

    private void tickRematch() {
        long now = System.currentTimeMillis();
        if (players.size() < 2) {
            rematchAt = 0L;
            return;
        }
        if (now - lastRemindAt >= 5000) {
            lastRemindAt = now;
            sendBoth("messages.game.rematch",
                    "%seconds%", String.valueOf(Math.max(1, (rematchAt - now + 999) / 1000)));
        }
        if (now >= rematchAt) {
            rematchAt = 0L;
            startGame();
        }
    }

    /**
     * 键盘输入：把玩家面朝方向映射到棋盘行列（与 YunqiRenju 相同的象限逆旋转），
     * 光标模式移动 ↓ 箭头，幽灵模式移动幽灵棋子；空格选中/确认，Ctrl 取消。
     */
    private void handleInput(Player player, org.bukkit.Input input, long now) {
        long interval = Math.max(50, plugin.getConfig().getLong("game.move-interval-ms", 200));
        Vector dir = player.getLocation().getDirection();
        double dx = dir.getX();
        double dz = dir.getZ();
        double lx = dx;
        double lz = dz;
        switch (board.quadrant()) {
            case 1 -> {
                lx = dz;
                lz = -dx;
            }
            case 2 -> {
                lx = -dx;
                lz = -dz;
            }
            case 3 -> {
                lx = -dz;
                lz = dx;
            }
            default -> {
            }
        }
        int fx = Math.abs(lx) >= Math.abs(lz) ? (lx >= 0 ? 1 : -1) : 0;
        int fz = fx == 0 ? (lz >= 0 ? 1 : -1) : 0;
        if (fx == 0 && fz == 0) {
            fz = 1;
        }
        int dr = 0;
        int dc = 0;
        if (input.isForward()) {
            dr += fz;
            dc += fx;
        }
        if (input.isBackward()) {
            dr -= fz;
            dc -= fx;
        }
        if (input.isLeft()) {
            dr -= fx;
            dc += fz;
        }
        if (input.isRight()) {
            dr += fx;
            dc -= fz;
        }
        boolean moved = dr != 0 || dc != 0;
        if (moved && now - lastMoveAt >= interval) {
            lastMoveAt = now;
            if (selected == null) {
                moveCursor(dr, dc);
            } else {
                moveGhost(dr, dc);
            }
        }
        if (input.isJump() && now - lastPlaceAt >= Math.max(300, interval)) {
            lastPlaceAt = now;
            if (selected == null) {
                trySelect();
            } else {
                tryConfirmMove();
            }
        }
        if (selected != null && input.isSprint() && now - lastCancelAt >= 300) {
            lastCancelAt = now;
            cancelSelection();
        }
    }

    private void moveCursor(int dr, int dc) {
        int[] pos = cursorPos.get(current);
        int nr = Math.max(0, Math.min(Board.ROWS - 1, pos[0] + dr));
        int nc = Math.max(0, Math.min(Board.COLS - 1, pos[1] + dc));
        if (nr == pos[0] && nc == pos[1]) {
            return;
        }
        pos[0] = nr;
        pos[1] = nc;
        if (cursor != null && cursor.isValid()) {
            cursor.teleport(board.pointLocation(plugin, nr, nc, cursorHover()));
        }
    }

    private void moveGhost(int dr, int dc) {
        if (ghostPos == null) {
            return;
        }
        int nr = Math.max(0, Math.min(Board.ROWS - 1, ghostPos[0] + dr));
        int nc = Math.max(0, Math.min(Board.COLS - 1, ghostPos[1] + dc));
        if (nr == ghostPos[0] && nc == ghostPos[1]) {
            return;
        }
        moveGhostTo(nr, nc);
    }

    private void trySelect() {
        if (state != State.PLAYING) {
            return;
        }
        int[] pos = cursorPos.get(current);
        Piece piece = grid[pos[0]][pos[1]];
        // 只能选中己方棋子；空位或对方棋子不响应
        if (piece == null || piece.side() != current) {
            return;
        }
        selectPiece(pos[0], pos[1]);
    }

    // ==================== 结算 ====================

    /** 结束对局并结算战绩（winner 为获胜方；本插件无平局判定）。 */
    private void endGame(Side winner, Result result) {
        removeCursor();
        clearGhost();
        state = State.WAITING;
        Side loser = winner.other();
        String winnerName = playerNames.getOrDefault(winner, "?");
        String loserName = playerNames.getOrDefault(loser, "?");
        // 战绩
        UUID winnerUuid = players.get(winner);
        UUID loserUuid = players.get(loser);
        plugin.stats().recordResult(winnerUuid, winnerName, loserUuid);
        Player winnerPlayer = playerOf(winner);
        Player loserPlayer = playerOf(loser);
        if (winnerPlayer != null) {
            plugin.sendStats(winnerPlayer, winnerUuid);
            playSound(plugin.raw("sounds.win"));
        }
        if (loserPlayer != null) {
            plugin.send(loserPlayer, "messages.game.record-loss");
            playSound(plugin.raw("sounds.lose"));
        }
        // 结果播报
        switch (result) {
            case CHECKMATE -> sendBoth("messages.game.checkmate", "%winner%", winnerName, "%loser%", loserName);
            case STALEMATE -> sendBoth("messages.game.stalemate", "%winner%", winnerName, "%loser%", loserName);
            case TIMEOUT -> sendBoth("messages.game.timeout", "%player%", loserName);
            case SURRENDER -> sendBoth("messages.game.surrender", "%player%", loserName);
            case QUIT -> sendBoth("messages.game.opponent-quit", "%player%", loserName);
        }
        broadcastWin(winnerUuid, winnerName, loserName, winner.display(plugin));
        updateHologram();
        // 对局结束：双方直接下座，不留坐
        confirmedExit.clear();
        rematchAt = 0L;
        sendBoth("messages.game.game-over");
        for (Side side : Side.values()) {
            clearSeat(side);
        }
    }

    private void broadcastWin(UUID winnerUuid, String winner, String loser, String piece) {
        if (!plugin.getConfig().getBoolean("broadcast.enabled", true)) {
            return;
        }
        int streak = winnerUuid != null ? plugin.stats().streakOf(winnerUuid) : 0;
        String big = plugin.raw("broadcast.big-win.format");
        if (plugin.getConfig().getBoolean("broadcast.big-win.enabled", true)
                && streak >= plugin.getConfig().getInt("broadcast.big-win.min-streak", 3)) {
            Bukkit.getServer().broadcastMessage(Text.color(Text.format(plugin.raw("prefix") + big,
                    "%winner%", winner, "%streak%", String.valueOf(streak))));
        } else {
            Bukkit.getServer().broadcastMessage(Text.color(Text.format(plugin.raw("prefix") + plugin.raw("broadcast.win-format"),
                    "%winner%", winner, "%loser%", loser, "%piece%", piece)));
        }
    }

    private void sendBoth(String path, String... kv) {
        for (Side side : Side.values()) {
            Player player = playerOf(side);
            if (player != null) {
                plugin.send(player, path, kv);
            }
        }
    }

    /** 在棋盘位置广播音效：附近所有玩家（不限对局双方）都能听到。 */
    private void playSound(String sound) {
        if (sound == null || sound.isEmpty()) {
            return;
        }
        org.bukkit.Sound resolved = resolveSound(sound);
        if (resolved == null) {
            return;
        }
        World world = board.world();
        if (world != null) {
            Location center = new Location(world, board.getCx() + 0.5, board.groundY(), board.getCz() + 0.5);
            world.playSound(center, resolved, 1f, 1f);
        }
    }

    private org.bukkit.Sound resolveSound(String sound) {
        if (sound == null || sound.isEmpty()) {
            return null;
        }
        try {
            NamespacedKey key = NamespacedKey.fromString(sound.toLowerCase());
            return key == null ? null : Registry.SOUNDS.get(key);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    // ==================== 持久化 / 清理 ====================

    /** 当前盘面快照（[行, 列, 1红/2黑, 兵种序号+1]），供持久化保存。 */
    public List<int[]> pieceSnapshot() {
        List<int[]> list = new ArrayList<>();
        if (grid == null) {
            return list;
        }
        for (int r = 0; r < Board.ROWS; r++) {
            for (int c = 0; c < Board.COLS; c++) {
                Piece p = grid[r][c];
                if (p != null) {
                    list.add(new int[]{r, c, p.side() == Side.RED ? 1 : 2, p.type().ordinal() + 1});
                }
            }
        }
        return list;
    }

    /** 从持久化恢复残局（仅重建棋子显示，对局仍为等待中，重新开局会重摆）。 */
    public void restorePieces(List<int[]> snapshot) {
        clearPieces();
        grid = new Piece[Board.ROWS][Board.COLS];
        for (int[] p : snapshot) {
            if (p == null || p.length < 4) {
                continue;
            }
            int r = p[0];
            int c = p[1];
            if (r < 0 || r >= Board.ROWS || c < 0 || c >= Board.COLS) {
                continue;
            }
            if (p[2] != 1 && p[2] != 2) {
                continue;
            }
            if (p[3] < 1 || p[3] > PieceType.values().length) {
                continue;
            }
            if (grid[r][c] != null) {
                continue;
            }
            Side side = p[2] == 1 ? Side.RED : Side.BLACK;
            PieceType type = PieceType.values()[p[3] - 1];
            grid[r][c] = new Piece(side, type);
            spawnPiece(r, c, grid[r][c]);
        }
        rebuildCaptured();
    }

    /** 棋盘被删除时彻底清理对局。 */
    public void voidGame() {
        disposed = true;
        closeMenus();
        removeCursor();
        clearGhost();
        state = State.WAITING;
        clearPieces();
        grid = null;
        rematchAt = 0L;
        for (Side side : Side.values()) {
            clearSeat(side);
        }
    }

    /** 关闭所有关联此对局的菜单，包括尚未入座的玩家。 */
    private void closeMenus() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getOpenInventory().getTopInventory().getHolder() instanceof Menus.Holder holder
                    && holder.game() == this) {
                player.closeInventory();
            }
        }
    }

    public boolean hasPlayers() {
        return !players.isEmpty();
    }

    /** 仅供无人入座时重载外观，保留残局展示。 */
    public void refreshAppearance() {
        List<int[]> snapshot = pieceSnapshot();
        closeMenus();
        clearPieces();
        board.spawnTable(plugin);
        if (!snapshot.isEmpty()) {
            restorePieces(snapshot);
        }
        updateHologram();
    }

    private void updateHologram() {
        String raw;
        if (state == State.PLAYING || players.size() >= 2) {
            raw = Text.format(plugin.raw("hologram.playing"),
                    "%red%", playerNames.getOrDefault(Side.RED, "?"),
                    "%black%", playerNames.getOrDefault(Side.BLACK, "?"));
            if (state == State.PLAYING) {
                String turnKey = current == Side.RED ? "hologram.turn-red" : "hologram.turn-black";
                raw = raw + "\n" + Text.format(plugin.raw(turnKey),
                        "%player%", playerNames.getOrDefault(current, "?"));
            }
        } else if (players.size() == 1) {
            Side taken = players.keySet().iterator().next();
            raw = Text.format(plugin.raw("hologram.waiting"),
                    "%player%", playerNames.getOrDefault(taken, "?"));
        } else {
            raw = plugin.raw("hologram.no-players");
        }
        board.updateHologram(Text.color(raw));
    }
}
