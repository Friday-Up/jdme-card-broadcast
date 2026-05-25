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

/**
 * 鉴权 Token 客户端：先取 appAccessToken（最长 30 天），再换 teamAccessToken（最长 2 小时）。
 *
 * 平台明确要求不要每次请求都获取，故内部做缓存（按 expireIn 时间，并预留 60 秒 buffer）。
 * 当业务接口提示 token 过期时（错误码或 401），调用 {@link #refresh()} 主动刷新。
 */
public class TokenClient {

    private static final Logger log = LoggerFactory.getLogger(TokenClient.class);
    private static final MediaType JSON_TYPE = MediaType.get("application/json; charset=utf-8");

    private volatile String teamAccessToken;
    private volatile long   teamTokenExpireAtMs;

    private volatile String appAccessToken;
    private volatile long   appTokenExpireAtMs;

    /**
     * 取当前可用的 teamAccessToken。过期或为空时自动刷新。
     */
    public synchronized String getTeamAccessToken() throws IOException {
        long now = System.currentTimeMillis();
        if (teamAccessToken == null || now >= teamTokenExpireAtMs) {
            refresh();
        }
        return teamAccessToken;
    }

    /**
     * 主动刷新：先确认 appAccessToken 有效，再换 teamAccessToken。
     */
    public synchronized void refresh() throws IOException {
        long now = System.currentTimeMillis();
        if (appAccessToken == null || now >= appTokenExpireAtMs) {
            fetchAppAccessToken();
        }
        fetchTeamAccessToken();
    }

    private void fetchAppAccessToken() throws IOException {
        JSONObject body = new JSONObject();
        body.put("appKey",    Config.APP_KEY);
        body.put("appSecret", Config.APP_SECRET);

        log.info("[Token] 获取 appAccessToken ...");
        JSONObject data = postForData(Config.URL_APP_TOKEN, body.toJSONString(), null);

        this.appAccessToken      = data.getString("appAccessToken");
        int expireIn             = data.getIntValue("expireIn");
        // 预留 60 秒 buffer
        this.appTokenExpireAtMs  = System.currentTimeMillis() + (Math.max(expireIn - 60, 60) * 1000L);
        log.info("[Token] appAccessToken 已缓存，expireIn={}s", expireIn);
    }

    private void fetchTeamAccessToken() throws IOException {
        JSONObject body = new JSONObject();
        body.put("appAccessToken", appAccessToken);
        body.put("openTeamId",     Config.OPEN_TEAM_ID);

        log.info("[Token] 获取 teamAccessToken ...");
        JSONObject data = postForData(Config.URL_TEAM_TOKEN, body.toJSONString(), null);

        this.teamAccessToken     = data.getString("teamAccessToken");
        int expireIn             = data.getIntValue("expireIn");
        this.teamTokenExpireAtMs = System.currentTimeMillis() + (Math.max(expireIn - 60, 60) * 1000L);
        log.info("[Token] teamAccessToken 已缓存，expireIn={}s", expireIn);
    }

    /**
     * POST 一段 JSON，返回 data 字段。失败抛 IOException。
     */
    private JSONObject postForData(String url, String json, String bearer) throws IOException {
        RequestBody rb = RequestBody.create(json, JSON_TYPE);
        Request.Builder rb2 = new Request.Builder()
                .url(url)
                .header("Content-Type", "application/json; charset=utf-8")
                .post(rb);
        if (bearer != null) {
            rb2.header("Authorization", "Bearer " + bearer);
        }

        try (Response resp = HttpClientHolder.INSTANCE.newCall(rb2.build()).execute()) {
            ResponseBody body = resp.body();
            String respStr = body == null ? "" : body.string();
            if (!resp.isSuccessful()) {
                throw new IOException("HTTP " + resp.code() + " 调用 " + url + " 失败：" + respStr);
            }

            JSONObject root = JSON.parseObject(respStr);
            if (root == null) {
                throw new IOException("响应不是合法 JSON：" + respStr);
            }
            int code = root.getIntValue("code");
            if (code != 0) {
                throw new IOException("接口返回错误 code=" + code + "，msg=" + root.getString("msg") + "，url=" + url);
            }
            JSONObject data = root.getJSONObject("data");
            if (data == null) {
                throw new IOException("响应缺少 data 字段：" + respStr);
            }
            return data;
        }
    }
}