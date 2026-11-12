package com.yunqi.xiangqi;

/** 棋子兵种。 */
public enum PieceType {

    GENERAL("general"),
    ADVISOR("advisor"),
    ELEPHANT("elephant"),
    HORSE("horse"),
    CHARIOT("chariot"),
    CANNON("cannon"),
    SOLDIER("soldier");

    private final String key;

    PieceType(String key) {
        this.key = key;
    }

    /** 该方该兵种在棋子方块上的悬浮字（pieces.red.general 等，可自定义）。 */
    public String display(YunqiXiangqi plugin, Side side) {
        return plugin.raw("pieces." + side.key() + "." + key);
    }
}
