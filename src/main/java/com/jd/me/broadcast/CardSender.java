package com.jd.me.broadcast;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.UUID;

/**
 * 互动卡片消息发送器。封装 sendJUEMsg 调用与 token 过期识别。
 */
public class CardSender {

    private static final Logger log = LoggerFactory.getLogger(CardSender.class);
    private static final MediaType JSON_TYPE = MediaType.get("application/json; charset=utf-8");

    private final TokenClient tokenClient;

    public CardSender(TokenClient tokenClient) {
        this.tokenClient = tokenClient;
    }

    /**
     * 给单个 erp 发送一张卡片。
     */
    public SendResult send(String erp) {
        String requestId = UUID.randomUUID().toString();
        JSONObject reqBody = buildRequestBody(erp, requestId);

        String token;
        try {
            token = tokenClient.getTeamAccessToken();
        } catch (IOException e) {
            return SendResult.fail("获取 teamAccessToken 失败：" + e.getMessage());
        }

        RequestBody body = RequestBody.create(reqBody.toJSONString(), JSON_TYPE);
        Request req = new Request.Builder()
                .url(Config.URL_SEND_JUE)
                .header("Content-Type", "application/json; charset=utf-8")
                .header("Authorization", "Bearer " + token)
                .post(body)
                .build();

        try (Response resp = HttpClientHolder.INSTANCE.newCall(req).execute()) {
            ResponseBody rb = resp.body();
            String respStr = rb == null ? "" : rb.string();

            if (resp.code() == 401) {
                return SendResult.tokenExpired("HTTP 401，疑似 token 过期：" + respStr);
            }
            if (!resp.isSuccessful()) {
                return SendResult.fail("HTTP " + resp.code() + "：" + respStr);
            }

            JSONObject root = JSON.parseObject(respStr);
            if (root == null) {
                return SendResult.fail("响应非 JSON：" + respStr);
            }
            int code = root.getIntValue("code");
            String msg = root.getString("msg");

            if (code == 0) {
                JSONObject data = root.getJSONObject("data");
                String cardMsgId = data == null ? null : data.getString("cardMsgId");
                return SendResult.ok(cardMsgId);
            }

            // token 过期相关错误码识别（开放平台常见做法：通过 msg 关键词判断）
            if (isTokenExpiredError(code, msg)) {
                return SendResult.tokenExpired("业务错误 code=" + code + ", msg=" + msg);
            }
            return SendResult.fail("业务错误 code=" + code + ", msg=" + msg);

        } catch (IOException e) {
            log.warn("[Send] 调用 sendJUEMsg 异常 erp={}, err={}", erp, e.getMessage());
            return SendResult.fail("IOException: " + e.getMessage());
        }
    }

    private boolean isTokenExpiredError(int code, String msg) {
        if (msg == null) return false;
        String m = msg.toLowerCase();
        return m.contains("token") && (m.contains("expire") || m.contains("invalid") || m.contains("过期") || m.contains("无效"));
    }

    /**
     * 组装新版接口请求体：
     * {
     *   "appId": "...",
     *   "erp": "...",
     *   "tenantId": "SF.JD.GROUP",
     *   "requestId": "...",
     *   "dateTime": 1713787005940,
     *   "params": {
     *     "robotId": "...",
     *     "data": {
     *       "reload": false,
     *       "cardData": {
     *         "templateCardId": "...",
     *         "templateCardVersion": "...",
     *         "templateCardVariable": { ... }
     *       }
     *     }
     *   }
     * }
     */
    private JSONObject buildRequestBody(String erp, String requestId) {
        JSONObject cardData = new JSONObject();
        cardData.put("templateCardId",       Config.TEMPLATE_CARD_ID);
        cardData.put("templateCardVersion",  Config.TEMPLATE_CARD_VERSION);
        cardData.put("templateCardVariable", Config.templateCardVariable());

        JSONObject data = new JSONObject();
        data.put("reload",   Config.RELOAD);
        data.put("cardData", cardData);

        JSONObject params = new JSONObject();
        params.put("robotId", Config.ROBOT_ID);
        params.put("data",    data);

        JSONObject root = new JSONObject(true); // 保持插入顺序
        root.put("appId",     Config.APP_KEY);
        root.put("erp",       erp);
        root.put("tenantId",  Config.TENANT_ID);
        root.put("requestId", requestId);
        root.put("dateTime",  System.currentTimeMillis());
        root.put("params",    params);
        return root;
    }
}