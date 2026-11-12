package com.yunqi.xiangqi;

/** 执子方：红 / 黑（红方先行）。 */
public enum Side {

    RED,
    BLACK;

    public Side other() {
        return this == RED ? BLACK : RED;
    }

    /** 聊天显示名（messages.game.red-name / black-name）。 */
    public String display(YunqiXiangqi plugin) {
        return plugin.raw("messages.game." + (this == RED ? "red-name" : "black-name"));
    }

    /** 配置键（join-menu / hologram / pieces 等用）。 */
    public String key() {
        return this == RED ? "red" : "black";
    }
}
