package com.yunqi.xiangqi;

/**
 * 中国象棋规则引擎。
 * 坐标系：row 0-9（0 为黑方底线，9 为红方底线），col 0-8。
 * 红方向 row 减小方向前进，黑方向 row 增大方向前进。
 *
 * <p>完整还原各兵种走法与全局规则：
 * 车（直线滑行）、马（日字 + 蹩马腿）、炮（直线滑行 / 隔一子吃）、
 * 相/象（田字 + 塞象眼 + 不过河）、仕/士（九宫斜行）、
 * 帅/将（九宫直行一步）、兵/卒（过河前直进，过河后可横走，不后退）；
 * 走子不得送将、不得与对方主帅照面；将死与困毙判负。</p>
 */
public final class Rules {

    public static final int ROWS = 10;
    public static final int COLS = 9;

    private Rules() {
    }

    // ==================== 兵种走法（伪合法，不含送将判定） ====================

    /**
     * (fr,fc) 的棋子走到 (tr,tc) 是否符合该兵种走法（不含"走后被将军"判定）。
     */
    public static boolean pseudoLegal(Piece[][] g, int fr, int fc, int tr, int tc) {
        if (fr < 0 || fr >= ROWS || fc < 0 || fc >= COLS
                || tr < 0 || tr >= ROWS || tc < 0 || tc >= COLS) {
            return false;
        }
        if (fr == tr && fc == tc) {
            return false;
        }
        Piece p = g[fr][fc];
        if (p == null) {
            return false;
        }
        Piece target = g[tr][tc];
        if (target != null && target.side() == p.side()) {
            return false; // 目标是己方棋子
        }
        int dr = tr - fr;
        int dc = tc - fc;
        switch (p.type()) {
            case GENERAL -> {
                // 帅/将：一步直行，不得出九宫
                return inPalace(p.side(), tr, tc) && Math.abs(dr) + Math.abs(dc) == 1;
            }
            case ADVISOR -> {
                // 仕/士：一步斜行，不得出九宫
                return inPalace(p.side(), tr, tc) && Math.abs(dr) == 1 && Math.abs(dc) == 1;
            }
            case ELEPHANT -> {
                // 相/象：田字行走，塞象眼禁走，不得过河（象眼为田字中心点）
                if (Math.abs(dr) != 2 || Math.abs(dc) != 2) {
                    return false;
                }
                if (crossedRiver(p.side(), tr)) {
                    return false;
                }
                return g[(fr + tr) / 2][(fc + tc) / 2] == null;
            }
            case HORSE -> {
                // 马：日字行走，蹩马腿禁走（马腿为紧邻起点的一格）
                if (Math.abs(dr) == 1 && Math.abs(dc) == 2) {
                    return g[fr][fc + dc / 2] == null;
                }
                if (Math.abs(dr) == 2 && Math.abs(dc) == 1) {
                    return g[fr + dr / 2][fc] == null;
                }
                return false;
            }
            case CHARIOT -> {
                // 车：直线滑行，路径不得有子，可直吃终点敌子
                if (dr != 0 && dc != 0) {
                    return false;
                }
                return countBetween(g, fr, fc, tr, tc) == 0;
            }
            case CANNON -> {
                // 炮：不吃子时直线滑行路径不得有子；吃子时必须恰好隔一个炮架
                if (dr != 0 && dc != 0) {
                    return false;
                }
                if (target == null) {
                    return countBetween(g, fr, fc, tr, tc) == 0;
                }
                return countBetween(g, fr, fc, tr, tc) == 1;
            }
            case SOLDIER -> {
                // 兵/卒：过河前只能直进，过河后可横走，永不后退
                int forward = p.side() == Side.RED ? -1 : 1;
                if (dc == 0 && dr == forward) {
                    return true;
                }
                return dr == 0 && Math.abs(dc) == 1 && crossedRiver(p.side(), fr);
            }
        }
        return false;
    }

    /** (r,c) 是否在该方的九宫内。 */
    private static boolean inPalace(Side side, int r, int c) {
        if (c < 3 || c > 5) {
            return false;
        }
        return side == Side.BLACK ? r >= 0 && r <= 2 : r >= 7 && r <= 9;
    }

    /** 该方棋子位于第 r 行是否已过河（进入对方半场）。 */
    private static boolean crossedRiver(Side side, int r) {
        return side == Side.RED ? r <= 4 : r >= 5;
    }

    /** (fr,fc) 到 (tr,tc) 直线路径中间（不含两端）的棋子数。 */
    private static int countBetween(Piece[][] g, int fr, int fc, int tr, int tc) {
        int dr = Integer.compare(tr, fr);
        int dc = Integer.compare(tc, fc);
        int r = fr + dr;
        int c = fc + dc;
        int count = 0;
        while (r != tr || c != tc) {
            if (g[r][c] != null) {
                count++;
            }
            r += dr;
            c += dc;
        }
        return count;
    }

    // ==================== 将军 / 完整合法性 ====================

    /** side 的将/帅是否正被攻击（含将帅照面）。找不到将时按被将处理（防御性）。 */
    public static boolean inCheck(Piece[][] g, Side side) {
        int[] king = findKing(g, side);
        if (king == null) {
            return true;
        }
        int kr = king[0];
        int kc = king[1];
        // 1) 四条直线：车、炮（隔一炮架）；仅同列射线判定将帅照面
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int[] d : dirs) {
            Piece first = null;
            Piece second = null;
            int r = kr + d[0];
            int c = kc + d[1];
            while (r >= 0 && r < ROWS && c >= 0 && c < COLS) {
                Piece piece = g[r][c];
                if (piece != null) {
                    if (first == null) {
                        first = piece;
                    } else {
                        second = piece;
                        break;
                    }
                }
                r += d[0];
                c += d[1];
            }
            if (first != null && first.side() != side) {
                if (first.type() == PieceType.CHARIOT) {
                    return true;
                }
                if (d[1] == 0 && first.type() == PieceType.GENERAL) {
                    return true; // 同列且中间无子才算将帅照面
                }
            }
            if (second != null && second.side() != side && second.type() == PieceType.CANNON) {
                return true; // 隔一炮架将军
            }
        }
        // 2) 马（注意蹩马腿：马跳向将时紧邻马的拐脚点须无子）
        for (int dr = -2; dr <= 2; dr++) {
            for (int dc = -2; dc <= 2; dc++) {
                if (Math.abs(dr) + Math.abs(dc) != 3) {
                    continue; // 只看日字位
                }
                int r = kr + dr;
                int c = kc + dc;
                if (r < 0 || r >= ROWS || c < 0 || c >= COLS) {
                    continue;
                }
                Piece piece = g[r][c];
                if (piece == null || piece.side() == side || piece.type() != PieceType.HORSE) {
                    continue;
                }
                int legR = Math.abs(dr) == 2 ? r - dr / 2 : r;
                int legC = Math.abs(dc) == 2 ? c - dc / 2 : c;
                if (g[legR][legC] == null) {
                    return true;
                }
            }
        }
        // 3) 相邻敌将按九宫一步走法判定；兵/卒可直进吃，过河后可横吃
        int[][] squares = {{kr + 1, kc}, {kr - 1, kc}, {kr, kc + 1}, {kr, kc - 1}};
        for (int[] s : squares) {
            int r = s[0];
            int c = s[1];
            if (r < 0 || r >= ROWS || c < 0 || c >= COLS) {
                continue;
            }
            Piece piece = g[r][c];
            if (piece == null || piece.side() == side) {
                continue;
            }
            if (piece.type() == PieceType.GENERAL && pseudoLegal(g, r, c, kr, kc)) {
                return true;
            }
            if (piece.type() != PieceType.SOLDIER) {
                continue;
            }
            int forward = piece.side() == Side.RED ? -1 : 1;
            boolean facing = c == kc && r == kr - forward;
            boolean flanking = r == kr && crossedRiver(piece.side(), r);
            if (facing || flanking) {
                return true;
            }
        }
        return false;
    }

    /** 完整合法性：兵种走法正确，且走后己方将/帅不被将军（含不得送照面）。 */
    public static boolean isLegal(Piece[][] g, int fr, int fc, int tr, int tc) {
        if (!pseudoLegal(g, fr, fc, tr, tc)) {
            return false;
        }
        Piece mover = g[fr][fc];
        Piece captured = g[tr][tc];
        g[tr][tc] = mover;
        g[fr][fc] = null;
        boolean safe = !inCheck(g, mover.side());
        g[fr][fc] = mover;
        g[tr][tc] = captured;
        return safe;
    }

    /** side 是否还有任何一步合法棋（将死 / 困毙判定用）。 */
    public static boolean hasAnyLegalMove(Piece[][] g, Side side) {
        for (int fr = 0; fr < ROWS; fr++) {
            for (int fc = 0; fc < COLS; fc++) {
                Piece p = g[fr][fc];
                if (p == null || p.side() != side) {
                    continue;
                }
                for (int tr = 0; tr < ROWS; tr++) {
                    for (int tc = 0; tc < COLS; tc++) {
                        if (isLegal(g, fr, fc, tr, tc)) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    /** 找 side 的将/帅位置；找不到返回 null。 */
    private static int[] findKing(Piece[][] g, Side side) {
        for (int r = 0; r < ROWS; r++) {
            for (int c = 0; c < COLS; c++) {
                Piece p = g[r][c];
                if (p != null && p.side() == side && p.type() == PieceType.GENERAL) {
                    return new int[]{r, c};
                }
            }
        }
        return null;
    }

    /** 标准开局盘面（黑方在 row 0-4，红方在 row 5-9）。 */
    public static Piece[][] initialPosition() {
        Piece[][] g = new Piece[ROWS][COLS];
        PieceType[] back = {
                PieceType.CHARIOT, PieceType.HORSE, PieceType.ELEPHANT, PieceType.ADVISOR,
                PieceType.GENERAL, PieceType.ADVISOR, PieceType.ELEPHANT, PieceType.HORSE,
                PieceType.CHARIOT};
        for (int c = 0; c < COLS; c++) {
            g[0][c] = new Piece(Side.BLACK, back[c]);
            g[9][c] = new Piece(Side.RED, back[c]);
        }
        g[2][1] = new Piece(Side.BLACK, PieceType.CANNON);
        g[2][7] = new Piece(Side.BLACK, PieceType.CANNON);
        g[7][1] = new Piece(Side.RED, PieceType.CANNON);
        g[7][7] = new Piece(Side.RED, PieceType.CANNON);
        for (int c = 0; c < COLS; c += 2) {
            g[3][c] = new Piece(Side.BLACK, PieceType.SOLDIER);
            g[6][c] = new Piece(Side.RED, PieceType.SOLDIER);
        }
        return g;
    }
}
