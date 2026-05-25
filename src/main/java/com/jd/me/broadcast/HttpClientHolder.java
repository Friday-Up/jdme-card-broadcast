package com.jd.me.broadcast;

import okhttp3.OkHttpClient;

import java.util.concurrent.TimeUnit;

/**
 * 全局共享的 OkHttpClient，避免每次请求都创建新连接池。
 */
public class HttpClientHolder {

    public static final OkHttpClient INSTANCE = new OkHttpClient.Builder()
            .connectTimeout(5,  TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build();

    private HttpClientHolder() {}
}