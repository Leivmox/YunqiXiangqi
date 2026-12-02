package com.yunqi.xiangqi;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.TextDisplay;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * 一张中国象棋棋盘（9 路 × 10 路交点）：实体拼装，不占用真实方块。
 * 底板与格线是贴地的 BlockDisplay（含河界断线与九宫斜线），
 * 可选拼"楚河 汉界"字样；交互由一个覆盖全盘的 Interaction 承接（右键打开加入菜单）。
 * 棋盘朝向 yaw 吸附到 90 度倍数，布局坐标通过 rotate() 映射到世界坐标：
 * row 0（黑方底线）位于布局 -Z 侧，row 9（红方底线）位于布局 +Z 侧。
 * 所有实体不持久化：插件加载时重建、卸载时销毁。
 */
public class Board {

    public static final int ROWS = 10;
    public static final int COLS = 9;

    private final String name;
    private final String worldName;
    // 棋盘中心所在的地面方块（groundY = cy + 1 为地面高度）
    private final int cx;
    private final int cy;
    private final int cz;
    // 棋盘朝向（创建时吸附到 90 度倍数）
    private final float yaw;

    private final List<Entity> parts = new ArrayList<>();
    private UUID interactionId;
    private TextDisplay hologram;
    private World ticketWorld;
    private final Set<BoardManager.ChunkPosition> ticketChunks = new LinkedHashSet<>();

    public Board(String name, String worldName, int cx, int cy, int cz, float yaw) {
        this.name = name;
        this.worldName = worldName;
        this.cx = cx;
        this.cy = cy;
        this.cz = cz;
        this.yaw = yaw;
    }

    public String getName() {
        return name;
    }

    public String getWorldName() {
        return worldName;
    }

    public int getCx() {
        return cx;
    }

    public int getCy() {
        return cy;
    }

    public int getCz() {
        return cz;
    }

    public float getYaw() {
        return yaw;
    }

    public World world() {
        return Bukkit.getWorld(worldName);
    }

    /** 该 Interaction 是否属于本棋盘（右键加入对局）。 */
    public boolean ownsInteraction(UUID uuid) {
        return uuid != null && uuid.equals(interactionId);
    }

    // ==================== 尺寸参数（table 配置段） ====================

    public double spacing(YunqiXiangqi plugin) {
        double v = plugin.getConfig().getDouble("table.spacing", 0.45);
        return v > 0.1 ? v : 0.45;
    }

    public double margin(YunqiXiangqi plugin) {
        double v = plugin.getConfig().getDouble("table.margin", 0.25);
        return v >= 0.05 ? v : 0.25;
    }

    /** 布局 X 方向（9 路）的全宽。 */
    public double boardWidthX(YunqiXiangqi plugin) {
        return (COLS - 1) * spacing(plugin) + 2 * margin(plugin);
    }

    /** 布局 Z 方向（10 路）的全长。 */
    public double boardLengthZ(YunqiXiangqi plugin) {
        return (ROWS - 1) * spacing(plugin) + 2 * margin(plugin);
    }

    /** 棋盘外接正方形边宽（交互盒 / 区块加载 / 重叠检测用）。 */
    public double tableWidth(YunqiXiangqi plugin) {
        return Math.max(boardWidthX(plugin), boardLengthZ(plugin));
    }

    /** 全向保守 AABB 半宽：覆盖所有象限、阵亡区三列、座位及配置偏移。 */
    double coverageHalfWidth(YunqiXiangqi plugin) {
        double dist = plugin.getConfig().getDouble("seat.distance", 0.6);
        double seatHalf = tableWidth(plugin) / 2 + (dist >= 0.1 ? dist : 0.6) + 0.6;
        double lineOffset = Math.max(Math.abs(plugin.getConfig().getDouble("table.line-offset-x", 0)),
                Math.abs(plugin.getConfig().getDouble("table.line-offset-z", 0)));
        double pieceOffset = Math.max(Math.abs(plugin.getConfig().getDouble("piece.offset-x", 0)),
                Math.abs(plugin.getConfig().getDouble("piece.offset-z", 0)));
        double textOffset = Math.max(Math.abs(plugin.getConfig().getDouble("text.offset-x", 0)),
                Math.abs(plugin.getConfig().getDouble("text.offset-z", 0)));
        // 最外侧阵亡位 col -3/11，离中心七个间距；文字校正与显示宽度也留出空间。
        double pieceHalf = 7 * spacing(plugin) + pieceOffset + textOffset
                + Math.max(1.0, textScale(plugin) * (1 + textCenterOffset(plugin)));
        double tableHalf = tableWidth(plugin) / 2 + Math.max(lineOffset, textOffset) + 1.0;
        return Math.max(seatHalf, Math.max(pieceHalf, tableHalf));
    }

    public double groundY() {
        return cy + 1.0;
    }

    /** 棋盘朝向象限（0-3，每 90 度一档）。 */
    public int quadrant() {
        return Math.round(yaw / 90f) & 3;
    }

    /** 布局坐标 -> 世界偏移（随象限旋转 90 度的倍数）。 */
    private double[] rotate(double lx, double lz) {
        return switch (quadrant()) {
            case 1 -> new double[]{-lz, lx};
            case 2 -> new double[]{-lx, -lz};
            case 3 -> new double[]{lz, -lx};
            default -> new double[]{lx, lz};
        };
    }

    /** 棋盘中心（地面高度）。 */
    public Location center() {
        return new Location(world(), cx + 0.5, groundY(), cz + 0.5);
    }

    /**
     * 第 (row, col) 个棋位交点的世界坐标（地面上方 hover 格）。
     * piece.offset-x/y/z 为棋子体系（棋子/幽灵/光标/棋子文字）的世界坐标整体偏移。
     */
    public Location pointLocation(YunqiXiangqi plugin, int row, int col, double hover) {
        World world = world();
        double lx = (col - (COLS - 1) / 2.0) * spacing(plugin);
        double lz = (row - (ROWS - 1) / 2.0) * spacing(plugin);
        double[] r = rotate(lx, lz);
        double ox = plugin.getConfig().getDouble("piece.offset-x", 0);
        double oy = plugin.getConfig().getDouble("piece.offset-y", 0);
        double oz = plugin.getConfig().getDouble("piece.offset-z", 0);
        return new Location(world, cx + 0.5 + r[0] + ox, groundY() + hover + oy, cz + 0.5 + r[1] + oz);
    }

    /** 座位位置：黑方坐在布局 -Z 侧、红方坐在 +Z 侧，均面朝棋盘中心。 */
    public Location seatLocation(YunqiXiangqi plugin, Side side) {
        World world = world();
        double dist = plugin.getConfig().getDouble("seat.distance", 0.6);
        double off = tableWidth(plugin) / 2 + (dist >= 0.1 ? dist : 0.6);
        double lz = side == Side.BLACK ? -off : off;
        double[] r = rotate(0, lz);
        float yawFace = this.yaw + (side == Side.BLACK ? 0f : 180f);
        double y = groundY() + plugin.getConfig().getDouble("seat.height", 0.55);
        double pitch = plugin.getConfig().getDouble("seat.pitch", 20);
        float clampedPitch = (float) Math.max(-90, Math.min(90, Double.isNaN(pitch) ? 20 : pitch));
        return new Location(world, cx + 0.5 + r[0], y, cz + 0.5 + r[1], yawFace, clampedPitch);
    }

    // ==================== 材质与文字 ====================

    /** 棋子方块材质（红黑同色，仅以悬浮字颜色区分）。 */
    public Material pieceMaterial(YunqiXiangqi plugin, Side side) {
        String key = side == Side.RED ? "piece.material-red" : "piece.material-black";
        String fallback = side == Side.RED ? "RED_TERRACOTTA" : "BLACK_TERRACOTTA";
        Material m = Material.matchMaterial(plugin.getConfig().getString(key, fallback));
        return m != null && m.isBlock() ? m : Material.matchMaterial(fallback);
    }

    /** 幽灵棋子（玻璃预览）材质。 */
    public Material ghostMaterial(YunqiXiangqi plugin) {        Material m = Material.matchMaterial(plugin.getConfig().getString("ghost.material", "GLASS"));
        return m != null && m.isBlock() ? m : Material.GLASS;
    }

    /** 幽灵棋子非法落点闪红材质。 */
    public Material ghostFlashMaterial(YunqiXiangqi plugin) {
        Material m = Material.matchMaterial(plugin.getConfig().getString("ghost.flash-material", "RED_STAINED_GLASS"));
        return m != null && m.isBlock() ? m : Material.RED_STAINED_GLASS;
    }

    /** 光标方块材质（随 WASD 移动的玻璃方块）。 */
    public Material cursorMaterial(YunqiXiangqi plugin) {
        Material m = Material.matchMaterial(plugin.getConfig().getString("cursor.material", "GLASS"));
        return m != null && m.isBlock() ? m : Material.GLASS;
    }

    /** 棋子悬浮字缩放。 */
    public double textScale(YunqiXiangqi plugin) {
        double v = plugin.getConfig().getDouble("text.scale", 0.42);
        return (v >= 0.05 && v <= 2) ? v : 0.42;
    }

    /**
     * 平铺字沿读者方向的居中校正系数（乘以字大小）：
     * 调大字往读者方向偏，调小往远端偏；0.123 时汉字字心基本落在棋位中心。
     */
    public double textCenterOffset(YunqiXiangqi plugin) {
        double v = plugin.getConfig().getDouble("text.center-offset", 0.123);
        return (v >= 0 && v <= 0.4) ? v : 0.123;
    }

    /**
     * 平铺悬浮字的朝向 yaw：文字平躺在棋盘上，从 reader 一侧可读。
     * 黑方棋子的字从黑方（布局 -Z）一侧可读，红方从红方（布局 +Z）一侧可读。
     */
    public float textYaw(Side reader) {
        double[] d = rotate(0, -1);
        float yaw = (float) Math.toDegrees(Math.atan2(-d[0], d[1]));
        return reader == Side.BLACK ? yaw : yaw + 180f;
    }

    /**
     * 棋子上方平铺文字的锚点位置：棋位交点 + 面向阅读方的居中校准
     * （文字自锚点向"上方"延伸，平铺后视觉中心偏向远端，向读者平移约半个字高校正）。
     *
     * @param topHover 文字锚点离地高度（调用方传 棋子顶面 + text.hover 或 幽灵顶面 + text.hover）
     */
    public Location pieceTextLocation(YunqiXiangqi plugin, int row, int col, Side reader, double topHover) {
        World world = world();
        double lx = (col - (COLS - 1) / 2.0) * spacing(plugin);
        double lz = (row - (ROWS - 1) / 2.0) * spacing(plugin);
        double[] r = rotate(lx, lz);
        double[] facing = reader == Side.BLACK ? rotate(0, -1) : rotate(0, 1);
        double calib = textCenterOffset(plugin) * textScale(plugin);
        double ox = plugin.getConfig().getDouble("piece.offset-x", 0)
                + plugin.getConfig().getDouble("text.offset-x", 0);
        double oy = plugin.getConfig().getDouble("piece.offset-y", 0)
                + plugin.getConfig().getDouble("text.offset-y", 0);
        double oz = plugin.getConfig().getDouble("piece.offset-z", 0)
                + plugin.getConfig().getDouble("text.offset-z", 0);
        Location loc = new Location(world,
                cx + 0.5 + r[0] + facing[0] * calib + ox,
                groundY() + topHover + oy,
                cz + 0.5 + r[1] + facing[1] * calib + oz);
        loc.setYaw(textYaw(reader));
        loc.setPitch(0f);
        return loc;
    }

    /**
     * 生成一个平铺的 TextDisplay（棋子文字 / 河界文字共用）。
     * 文字平面躺平、正面朝上，从 loc 的 yaw 朝向一侧可读（loc 需已设好 yaw）。
     */
    public TextDisplay spawnFlatText(Location loc, String content, float scale) {
        World world = loc.getWorld();
        if (world == null) {
            return null;
        }
        return world.spawn(loc, TextDisplay.class, disp -> {
            disp.setText(content);
            disp.setBillboard(Display.Billboard.FIXED);
            disp.setAlignment(TextDisplay.TextAlignment.CENTER);
            disp.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            disp.setShadowed(false);
            disp.setSeeThrough(false);
            disp.setPersistent(false);
            disp.setTransformation(new Transformation(
                    new Vector3f(0f, 0f, 0f),
                    new AxisAngle4f((float) (-Math.PI / 2), 1f, 0f, 0f),
                    new Vector3f(scale, scale, scale),
                    new AxisAngle4f(0f, 0f, 0f, 1f)));
        });
    }

    /** 生成一块底面中心对齐 loc 的方块显示（棋子 / 幽灵棋子共用，正方形底免旋转）。 */
    public BlockDisplay spawnBlockBox(Location loc, Material material, double width, double height) {
        World world = loc.getWorld();
        if (world == null) {
            return null;
        }
        float fw = (float) width;
        float fh = (float) height;
        return world.spawn(loc, BlockDisplay.class, disp -> {
            disp.setBlock(material.createBlockData());
            disp.setTransformation(new Transformation(
                    new Vector3f(-fw / 2f, 0f, -fw / 2f),
                    new AxisAngle4f(0f, 0f, 0f, 1f),
                    new Vector3f(fw, fh, fw),
                    new AxisAngle4f(0f, 0f, 0f, 1f)));
            disp.setPersistent(false);
            disp.setInvulnerable(true);
            disp.setShadowRadius(0f);
        });
    }

    // ==================== 实体拼装 ====================

    /** 在棋盘中心 spawn 一块轴对齐 BlockDisplay（长宽随象限互换，保证贴合旋转后的棋盘）。 */
    private void addBlock(World world, Location center, Material material,
                          double w, double h, double d, double offX, double offZ, double bottomY,
                          double offWX, double offWY, double offWZ) {
        double qw = w;
        double qd = d;
        if ((quadrant() & 1) == 1) {
            qw = d;
            qd = w;
        }
        double[] r = rotate(offX, offZ);
        final float fw = (float) qw;
        final float fh = (float) h;
        final float fd = (float) qd;
        final float fb = (float) (bottomY + offWY);
        final double x = cx + 0.5 + r[0] + offWX;
        final double z = cz + 0.5 + r[1] + offWZ;
        Location loc = new Location(world, x, groundY(), z);
        BlockDisplay display = world.spawn(loc, BlockDisplay.class, disp -> {
            disp.setBlock(material.createBlockData());
            disp.setTransformation(new Transformation(
                    new Vector3f(-fw / 2f, fb, -fd / 2f),
                    new AxisAngle4f(0f, 0f, 0f, 1f),
                    new Vector3f(fw, fh, fd),
                    new AxisAngle4f(0f, 0f, 0f, 1f)));
            disp.setPersistent(false);
            disp.setInvulnerable(true);
            disp.setShadowRadius(0f);
        });
        parts.add(display);
    }

    /**
     * 在棋盘上 spawn 一块绕 Y 轴旋转的 BlockDisplay（九宫斜线）。
     * dirX/dirZ 为斜线的布局方向向量；实体 yaw 让方块局部 X 长轴对准世界方向。
     */
    private void addDiagonal(World world, Material material,
                             double len, double lw, double lh,
                             double dirX, double dirZ, double offX, double offZ, double bottomY,
                             double offWX, double offWY, double offWZ) {
        double[] r = rotate(offX, offZ);
        double[] worldDir = rotate(dirX, dirZ);
        Location loc = new Location(world,
                cx + 0.5 + r[0] + offWX, groundY() + offWY, cz + 0.5 + r[1] + offWZ);
        // 局部 +X 的世界方向 = (-cosθ, -sinθ)，令其对准 worldDir
        loc.setYaw((float) Math.toDegrees(Math.atan2(-worldDir[1], -worldDir[0])));
        final float fl = (float) len;
        final float fw = (float) lw;
        final float fh = (float) lh;
        final float fb = (float) bottomY;
        BlockDisplay display = world.spawn(loc, BlockDisplay.class, disp -> {
            disp.setBlock(material.createBlockData());
            disp.setTransformation(new Transformation(
                    new Vector3f(-fl / 2f, fb, -fw / 2f),
                    new AxisAngle4f(0f, 0f, 0f, 1f),
                    new Vector3f(fl, fh, fw),
                    new AxisAngle4f(0f, 0f, 0f, 1f)));
            disp.setPersistent(false);
            disp.setInvulnerable(true);
            disp.setShadowRadius(0f);
        });
        parts.add(display);
    }

    /** 生成棋盘全部实体（先清理旧实体再重建）。 */
    public void spawnTable(YunqiXiangqi plugin) {
        destroy(plugin);
        World world = world();
        if (world == null) {
            return;
        }
        setForceLoaded(plugin, true);
        Location center = center();
        double sp = spacing(plugin);

        Material grid = Material.matchMaterial(plugin.getConfig().getString("table.grid-material", "BROWN_TERRACOTTA"));
        if (grid == null || !grid.isBlock()) {
            grid = Material.BROWN_TERRACOTTA;
        }
        Material line = Material.matchMaterial(plugin.getConfig().getString("table.line-material", "BLACK_CONCRETE"));
        if (line == null || !line.isBlock()) {
            line = Material.BLACK_CONCRETE;
        }

        double baseThickness = plugin.getConfig().getDouble("table.base-thickness", 0.02);
        if (baseThickness < 0.005 || baseThickness > 0.2) {
            baseThickness = 0.02;
        }
        double lw = plugin.getConfig().getDouble("table.line-width", 0.02);
        if (lw < 0.006 || lw > 0.08) {
            lw = 0.02;
        }
        double lh = plugin.getConfig().getDouble("table.line-height", 0.02);
        if (lh < 0.006 || lh > 0.08) {
            lh = 0.02;
        }
        double lineFloat = plugin.getConfig().getDouble("table.line-float", 0.001);
        if (lineFloat < 0 || lineFloat > 0.02) {
            lineFloat = 0.001;
        }
        double extend = plugin.getConfig().getDouble("table.line-extend", 0.08);
        if (extend < 0 || extend > 0.5) {
            extend = 0.08;
        }
        double lox = plugin.getConfig().getDouble("table.line-offset-x", 0);
        double loy = plugin.getConfig().getDouble("table.line-offset-y", -0.02);
        double loz = plugin.getConfig().getDouble("table.line-offset-z", 0);
        double bottom = 0.002 + baseThickness + lineFloat;

        // 底板（棋盘底色，陶瓦）
        addBlock(world, center, grid, boardWidthX(plugin), baseThickness, boardLengthZ(plugin), 0, 0, 0.002, 0, 0, 0);

        // 10 条横线（贯穿全宽，随 line-extend 两端外伸）
        double hLen = (COLS - 1) * sp + 2 * extend;
        for (int row = 0; row < ROWS; row++) {
            double z = (row - (ROWS - 1) / 2.0) * sp;
            addBlock(world, center, line, hLen, lh, lw, 0, z, bottom, lox, loy, loz);
        }

        // 9 条竖线：两路边线贯穿，中间七路在河界（row 4-5 之间）断开
        double vLen = (ROWS - 1) * sp + 2 * extend;
        double segLen = 4 * sp; // 每段 5 个交点
        for (int col = 0; col < COLS; col++) {
            double x = (col - (COLS - 1) / 2.0) * sp;
            if (col == 0 || col == COLS - 1) {
                addBlock(world, center, line, lw, lh, vLen, x, 0, bottom, lox, loy, loz);
            } else {
                addBlock(world, center, line, lw, lh, segLen, x, -2.5 * sp, bottom, lox, loy, loz);
                addBlock(world, center, line, lw, lh, segLen, x, 2.5 * sp, bottom, lox, loy, loz);
            }
        }

        // 双方九宫斜线（各画 X 两笔，居中于九宫）
        double diag = 2 * sp * Math.sqrt(2);
        for (double z : new double[]{-3.5 * sp, 3.5 * sp}) {
            addDiagonal(world, line, diag, lw, lh, 1, 1, 0, z, bottom, lox, loy, loz);
            addDiagonal(world, line, diag, lw, lh, -1, 1, 0, z, bottom, lox, loy, loz);
        }

        // 最外层再圈一层的边框线：与最外侧棋盘线的间隔为 border-gap（默认与线同宽）
        if (plugin.getConfig().getBoolean("table.border-enabled", true)) {
            double gap = plugin.getConfig().getDouble("table.border-gap", -1);
            if (gap < 0.005 || gap > 0.5) {
                gap = lw;
            }
            double xr = (COLS - 1) / 2.0 * sp + gap + lw; // 框线中心 X
            double zr = (ROWS - 1) / 2.0 * sp + gap + lw; // 框线中心 Z
            // 横向外框两条（长度覆盖四角），竖向外框两条（正好接到横向外框两端）
            addBlock(world, center, line, 2 * xr + lw, lh, lw, 0, zr, bottom, lox, loy, loz);
            addBlock(world, center, line, 2 * xr + lw, lh, lw, 0, -zr, bottom, lox, loy, loz);
            addBlock(world, center, line, lw, lh, 2 * zr - lw, xr, 0, bottom, lox, loy, loz);
            addBlock(world, center, line, lw, lh, 2 * zr - lw, -xr, 0, bottom, lox, loy, loz);
        }

        // 炮位/兵位标记（传统象棋盘的交叉记号，用格线同款方块画角括号）：边缘列只画内侧
        if (plugin.getConfig().getBoolean("table.markers-enabled", true)) {
            double mgap = plugin.getConfig().getDouble("table.marker-gap", 0.03);
            if (mgap < 0.01 || mgap > 0.2) {
                mgap = 0.03;
            }
            double mlen = plugin.getConfig().getDouble("table.marker-length", 0.05);
            if (mlen < 0.02 || mlen > 0.2) {
                mlen = 0.05;
            }
            // 炮初始位 (2,1)/(2,7)/(7,1)/(7,7)；兵卒初始位 row 3/6 的 0,2,4,6,8 列
            int[][] marks = {
                {2, 1}, {2, 7}, {7, 1}, {7, 7},
                {3, 0}, {3, 2}, {3, 4}, {3, 6}, {3, 8},
                {6, 0}, {6, 2}, {6, 4}, {6, 6}, {6, 8}
            };
            for (int[] rc : marks) {
                int r = rc[0], c = rc[1];
                double lx = (c - (COLS - 1) / 2.0) * sp;
                double lz = (r - (ROWS - 1) / 2.0) * sp;
                // 四个象限各画一个由两条短线组成的角括号；最两侧的兵只画内侧两个象限
                for (int sx = -1; sx <= 1; sx += 2) {
                    if (c == 0 && sx < 0) {
                        continue;
                    }
                    if (c == COLS - 1 && sx > 0) {
                        continue;
                    }
                    for (int sz = -1; sz <= 1; sz += 2) {
                        // 竖臂：位于交点旁 sx 一侧，沿 Z 向外伸 mlen
                        addBlock(world, center, line, lw, lh, mlen,
                                lx + sx * mgap, lz + sz * (mgap + mlen / 2), bottom, lox, loy, loz);
                        // 横臂：位于交点旁 sz 一侧，沿 X 向外伸 mlen
                        addBlock(world, center, line, mlen, lh, lw,
                                lx + sx * (mgap + mlen / 2), lz + sz * mgap, bottom, lox, loy, loz);
                    }
                }
            }
        }

        // 楚河 汉界（河界中央字样，红方一侧可读）
        if (plugin.getConfig().getBoolean("table.river-text-enabled", true)) {
            String color = plugin.getConfig().getString("table.river-text-color", "&6");
            double scale = plugin.getConfig().getDouble("table.river-text-scale", 0.55);
            if (scale < 0.1 || scale > 2) {
                scale = 0.55;
            }
            String left = plugin.getConfig().getString("table.river-text-left", "楚 河");
            String right = plugin.getConfig().getString("table.river-text-right", "汉 界");
            double[] facing = rotate(0, 1);
            double calib = textCenterOffset(plugin) * scale;
            double ox = plugin.getConfig().getDouble("text.offset-x", 0);
            double oy = plugin.getConfig().getDouble("text.offset-y", 0);
            double oz = plugin.getConfig().getDouble("text.offset-z", 0);
            float yaw = textYaw(Side.RED);
            double hover = bottom + lh + 0.005 + oy;
            String[] contents = {left != null ? left : "", right != null ? right : ""};
            for (int i = 0; i < contents.length; i++) {
                double lx = i == 0 ? -2 * sp : 2 * sp;
                double[] r = rotate(lx, 0);
                Location loc = new Location(world,
                        cx + 0.5 + r[0] + facing[0] * calib + ox,
                        groundY() + hover,
                        cz + 0.5 + r[1] + facing[1] * calib + oz,
                        yaw, 0f);
                TextDisplay text = spawnFlatText(loc, Text.color(color + contents[i]), (float) scale);
                if (text != null) {
                    parts.add(text);
                }
            }
        }

        // 交互实体：覆盖整块棋盘，右键打开加入菜单
        double w = tableWidth(plugin);
        Interaction interaction = world.spawn(center, Interaction.class, e -> {
            e.setInteractionWidth((float) w);
            e.setInteractionHeight(0.5f);
            e.setResponsive(true);
            e.setPersistent(false);
        });
        parts.add(interaction);
        interactionId = interaction.getUniqueId();

        // 棋盘上方悬浮字
        double holoHeight = plugin.getConfig().getDouble("hologram.height", 2.2);
        if (holoHeight < 0.5) {
            holoHeight = 2.2;
        }
        Location holoLoc = new Location(world, cx + 0.5, groundY() + holoHeight, cz + 0.5);
        hologram = world.spawn(holoLoc, TextDisplay.class, e -> {
            e.setBillboard(Display.Billboard.CENTER);
            e.setPersistent(false);
            e.setShadowed(false);
            e.setSeeThrough(false);
            e.setText(Text.color(plugin.raw("hologram.no-players")));
        });
        parts.add(hologram);
    }

    /** 更新棋盘上方悬浮字内容（已着色文本，换行支持）。 */
    public void updateHologram(String coloredText) {
        if (hologram != null && hologram.isValid()) {
            hologram.setText(coloredText);
        }
    }

    /** 销毁棋盘所有实体（并释放强加载区块）。 */
    public void destroy(YunqiXiangqi plugin) {
        for (Entity part : parts) {
            if (part.isValid()) {
                part.remove();
            }
        }
        parts.clear();
        interactionId = null;
        hologram = null;
        setForceLoaded(plugin, false);
    }

    /** 强加载/释放棋盘覆盖的全部区块：棋盘约 4-5 米宽，可能跨越区块边界，
     *  非持久化实体所在区块卸载时会被永久丢弃（棋子/格线凭空消失），必须整片强加载。 */
    public void setForceLoaded(YunqiXiangqi plugin, boolean loaded) {
        if (!loaded) {
            if (ticketWorld != null) {
                for (BoardManager.ChunkPosition chunk : ticketChunks) {
                    plugin.boards().releaseChunk(ticketWorld, chunk);
                }
                ticketChunks.clear();
                ticketWorld = null;
            }
            return;
        }
        World world = world();
        if (world == null) {
            return;
        }
        if (ticketWorld != null && !ticketWorld.getUID().equals(world.getUID())) {
            setForceLoaded(plugin, false);
        }
        ticketWorld = world;
        double half = coverageHalfWidth(plugin);
        double centerX = cx + 0.5, centerZ = cz + 0.5;
        int minX = (int) Math.floor((centerX - half) / 16.0);
        int maxX = (int) Math.floor((centerX + half) / 16.0);
        int minZ = (int) Math.floor((centerZ - half) / 16.0);
        int maxZ = (int) Math.floor((centerZ + half) / 16.0);
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                BoardManager.ChunkPosition chunk = new BoardManager.ChunkPosition(x, z);
                if (!ticketChunks.contains(chunk)) {
                    plugin.boards().acquireChunk(world, chunk);
                    ticketChunks.add(chunk);
                }
            }
        }
    }
}
