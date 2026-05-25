package com.jd.me.broadcast;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;

/**
 * 集中配置类。**敏感信息（appKey / appSecret / openTeamId / robotId 等）一律不在源码里硬编码**，
 * 全部从外部 config.properties 读取；该文件已在 .gitignore 中，不会提交仓库。
 *
 * 读取优先级：
 *   1) 系统属性 -Dconfig=/path/to/xxx.properties
 *   2) 环境变量 JDME_BROADCAST_CONFIG=/path/to/xxx.properties
 *   3) 当前工作目录下的 config.properties
 *   4) classpath 下的 config.properties（用于打成可执行 jar 时把配置塞进去的场景）
 *
 * 单条配置项还支持环境变量覆盖（更适合 CI/CD），命名规则：
 *   appKey       -> JDME_APP_KEY
 *   appSecret    -> JDME_APP_SECRET
 *   openTeamId   -> JDME_OPEN_TEAM_ID
 *   robotId      -> JDME_ROBOT_ID
 *   tenantId     -> JDME_TENANT_ID
 *   ...（统一规则：驼峰转大写下划线 + JDME_ 前缀）
 */
public final class Config {

    // ============== 接口域名（无敏感性，硬编码即可） ==============
    public static final String HOST = "http://openme.jd.local";
    public static final String URL_APP_TOKEN  = HOST + "/open-api/auth/v1/app_access_token";
    public static final String URL_TEAM_TOKEN = HOST + "/open-api/auth/v1/team_access_token";
    public static final String URL_SEND_JUE   = HOST + "/open-api/suite/v1/timline/sendJUEMsg";

    // ============== 限流参数（无敏感性） ==============
    public static final double MAX_QPS = 18.0;
    public static final int    MAX_REQUESTS_PER_MINUTE = 900;
    public static final int    THREAD_POOL_SIZE = 10;
    public static final int    RETRY_TIMES = 2;
    public static final int    MAX_GLOBAL_RETRY_ROUND = 2;

    // ============== 输出路径（无敏感性） ==============
    public static final String OUTPUT_DIR    = "output";
    public static final String FAILED_FILE   = OUTPUT_DIR + "/failed.txt";
    public static final String SUCCESS_FILE  = OUTPUT_DIR + "/success.txt";

    // ============== 敏感 / 业务可变项（来自 config.properties） ==============
    public static final String      APP_KEY;
    public static final String      APP_SECRET;
    public static final String      OPEN_TEAM_ID;
    public static final String      ROBOT_ID;
    public static final String      TENANT_ID;
    public static final String      TEMPLATE_CARD_ID;
    public static final String      TEMPLATE_CARD_VERSION;
    public static final boolean     RELOAD;
    public static final String      ERP_FILE;
    private static final JSONObject TEMPLATE_CARD_VARIABLE;

    static {
        Properties p = loadProperties();

        APP_KEY               = required(p, "appKey");
        APP_SECRET            = required(p, "appSecret");
        OPEN_TEAM_ID          = required(p, "openTeamId");
        ROBOT_ID              = required(p, "robotId");
        TENANT_ID             = optional(p, "tenantId", "SF.JD.GROUP");
        TEMPLATE_CARD_ID      = required(p, "templateCardId");
        TEMPLATE_CARD_VERSION = optional(p, "templateCardVersion", "");
        RELOAD                = Boolean.parseBoolean(optional(p, "reload", "false"));
        ERP_FILE              = optional(p, "erpFile", "erp_list.txt");

        String varJson = optional(p, "templateCardVariable", "{}");
        try {
            TEMPLATE_CARD_VARIABLE = JSON.parseObject(varJson);
        } catch (Exception e) {
            throw new IllegalStateException("templateCardVariable 不是合法 JSON: " + varJson, e);
        }
    }

    /** 卡片绑定变量（防止外部修改单例，每次返回拷贝） */
    public static JSONObject templateCardVariable() {
        return TEMPLATE_CARD_VARIABLE == null ? new JSONObject() : new JSONObject(TEMPLATE_CARD_VARIABLE);
    }

    // ====================== 加载逻辑 ======================

    private static Properties loadProperties() {
        Properties p = new Properties();

        Path configPath = resolveConfigPath();
        if (configPath != null) {
            try (InputStream in = Files.newInputStream(configPath)) {
                p.load(in);
                System.out.println("[Config] 读取外部配置: " + configPath.toAbsolutePath());
                return p;
            } catch (IOException e) {
                throw new IllegalStateException("读取配置文件失败: " + configPath, e);
            }
        }

        // classpath 兜底
        try (InputStream in = Config.class.getClassLoader().getResourceAsStream("config.properties")) {
            if (in != null) {
                p.load(in);
                System.out.println("[Config] 读取 classpath:config.properties");
                return p;
            }
        } catch (IOException e) {
            throw new IllegalStateException("读取 classpath:config.properties 失败", e);
        }

        throw new IllegalStateException(
                "未找到 config.properties。请按以下任一方式提供：\n" +
                "  1) 在工作目录创建 config.properties（参考 config.properties.example）\n" +
                "  2) 通过 -Dconfig=/path/to/xxx.properties 指定\n" +
                "  3) 通过环境变量 JDME_BROADCAST_CONFIG 指定\n");
    }

    private static Path resolveConfigPath() {
        String fromSysProp = System.getProperty("config");
        if (fromSysProp != null && !fromSysProp.isEmpty()) return Paths.get(fromSysProp);

        String fromEnv = System.getenv("JDME_BROADCAST_CONFIG");
        if (fromEnv != null && !fromEnv.isEmpty()) return Paths.get(fromEnv);

        Path cwd = Paths.get("config.properties");
        if (Files.exists(cwd)) return cwd;

        return null;
    }

    private static String required(Properties p, String key) {
        String v = optional(p, key, null);
        if (v == null || v.isEmpty()) {
            throw new IllegalStateException("config.properties 缺少必填项: " + key);
        }
        return v;
    }

    /** 单项支持环境变量覆盖：appKey -> JDME_APP_KEY */
    private static String optional(Properties p, String key, String def) {
        String envKey = "JDME_" + key.replaceAll("([a-z])([A-Z])", "$1_$2").toUpperCase();
        String envVal = System.getenv(envKey);
        if (envVal != null && !envVal.isEmpty()) return envVal.trim();

        String v = p.getProperty(key);
        if (v == null) return def;
        v = v.trim();
        return v.isEmpty() ? def : v;
    }

    private Config() {}
}