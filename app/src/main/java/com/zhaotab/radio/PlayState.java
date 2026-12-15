package com.zhaotab.radio;

/** 播放状态机：UI 与服务共用，避免"标题栏说在播放、实际没声音"的状态错位。 */
public enum PlayState {
    IDLE("空闲"),
    CONNECTING("正在连接"),
    BUFFERING("缓冲中"),
    PLAYING("正在播放"),
    RECONNECTING("正在重连"),
    SWITCHING("正在换源"),
    PAUSED("已暂停"),
    FAILED("播放失败");

    public final String label;

    PlayState(String label) { this.label = label; }
}
