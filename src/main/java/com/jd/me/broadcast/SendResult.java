package com.jd.me.broadcast;

/**
 * 单次发送结果。
 */
public class SendResult {
    public final boolean success;
    /** 是否疑似 token 过期，需要刷新后重试 */
    public final boolean tokenExpired;
    /** 业务错误码 / HTTP 错误描述 */
    public final String  errorMsg;
    /** 成功时的消息 ID */
    public final String  cardMsgId;

    private SendResult(boolean success, boolean tokenExpired, String errorMsg, String cardMsgId) {
        this.success      = success;
        this.tokenExpired = tokenExpired;
        this.errorMsg     = errorMsg;
        this.cardMsgId    = cardMsgId;
    }

    public static SendResult ok(String cardMsgId) {
        return new SendResult(true, false, null, cardMsgId);
    }

    public static SendResult fail(String errorMsg) {
        return new SendResult(false, false, errorMsg, null);
    }

    public static SendResult tokenExpired(String errorMsg) {
        return new SendResult(false, true, errorMsg, null);
    }
}