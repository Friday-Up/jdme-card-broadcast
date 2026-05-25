<div align="center">

# 京 ME 互动卡片批量广播工具

**基于京 ME 开放平台，批量向指定 ERP 用户发送互动卡片消息**

*ERP 名单驱动 · 多轮重试 · 并发限流 · 一键执行*

[![Java](https://img.shields.io/badge/Java-8+-ED8B00?logo=openjdk&logoColor=white)](https://openjdk.org/)
[![Maven](https://img.shields.io/badge/Maven-3.x-C71A36?logo=apachemaven&logoColor=white)](https://maven.apache.org/)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](./LICENSE)
[![PRs Welcome](https://img.shields.io/badge/PRs-welcome-brightgreen.svg)](https://github.com/Friday-Up/jdme-card-broadcast/pulls)

[功能特性](#-功能特性) • [快速开始](#-快速开始) • [配置说明](#-配置说明) • [使用指南](#-使用指南) • [技术栈](#-技术栈) • [项目结构](#-项目结构)

</div>

---

## 简介

当需要向几百甚至上千名同事批量发送通知卡片时，手动逐个发送既耗时又容易遗漏。

**jdme-card-broadcast** 通过京 ME 开放平台的 `sendJUEMsg` 接口，实现"配置名单 → 一键群发"的自动化流程，内置并发控制、限流保护和多轮重试机制，确保大规模发送的稳定性。

---

## 功能特性

| 特性 | 说明 |
| --- | --- |
| 📋 **ERP 名单驱动** | 从文本文件读取接收人列表，支持注释、逗号分隔、自动去重去空 |
| 🔄 **多轮重试** | 单条消息指数退避重试 + 全局失败名单多轮递归重发 |
| ⚡ **并发限流** | Guava RateLimiter 控制 QPS，分钟级阈值保护，避免触发平台限流 |
| 🔐 **Token 自动管理** | appAccessToken / teamAccessToken 自动获取与缓存，过期自动刷新 |
| 📊 **结果落盘** | 发送完毕后自动输出成功 / 失败名单到 `output/` 目录 |
| 📦 **Fat JAR 打包** | maven-shade-plugin 打包可执行 JAR，无需额外依赖即可运行 |

---

## 快速开始

### 环境要求

- JDK 8+
- Maven 3.x
- 京 ME 开放平台应用凭证（appKey / appSecret / openTeamId / robotId）

### 1. 克隆项目

```bash
git clone https://github.com/Friday-Up/jdme-card-broadcast.git
cd jdme-card-broadcast
```

### 2. 修改配置

编辑 `src/main/java/com/jd/me/broadcast/Config.java`，填入你自己的应用凭证和卡片配置：

```java
public static final String APP_KEY      = "你的 appKey";
public static final String APP_SECRET   = "你的 appSecret";
public static final String OPEN_TEAM_ID = "你的 openTeamId";
public static final String ROBOT_ID     = "你的 robotId";
```

### 3. 准备 ERP 名单

编辑 `erp_list.txt`，每行一个 ERP，支持注释和逗号分隔：

```text
# 这是注释行，会被忽略
zhangsan
lisi, wangwu
zhaoliu
```

### 4. 构建并运行

```bash
# 构建 fat-jar
mvn clean package -DskipTests

# 运行（默认读取 erp_list.txt）
java -jar target/jdme-card-broadcast.jar

# 也可指定其他名单文件
java -jar target/jdme-card-broadcast.jar /path/to/your_erp_list.txt
```

---

## 配置说明

所有配置集中在 `Config.java` 中：

### 应用凭证

| 参数 | 说明 |
| --- | --- |
| `APP_KEY` | 京 ME 开放平台应用 Key |
| `APP_SECRET` | 应用 Secret（**请勿提交到公开仓库**） |
| `OPEN_TEAM_ID` | 团队 ID |
| `ROBOT_ID` | 机器人 ID |

### 卡片配置

| 参数 | 说明 |
| --- | --- |
| `TEMPLATE_CARD_ID` | 卡片模板 ID，使用平台标准模板时填 `templateMsgCard` |
| `TEMPLATE_CARD_VERSION` | 卡片版本号，自建卡片必填 |
| `templateCardVariable()` | 卡片绑定变量，无变量传空 `{}` |
| `RELOAD` | 是否千人千面，统一卡片填 `false` |

### 限流参数

| 参数 | 默认值 | 说明 |
| --- | --- | --- |
| `MAX_QPS` | 18 | 单接口最大 QPS（平台限制 20，留 buffer） |
| `MAX_REQUESTS_PER_MINUTE` | 900 | 每分钟最大请求数（平台限制 1000） |
| `THREAD_POOL_SIZE` | 10 | 并发线程池大小 |

### 重试参数

| 参数 | 默认值 | 说明 |
| --- | --- | --- |
| `RETRY_TIMES` | 2 | 单条消息最大重试次数（不含首发） |
| `MAX_GLOBAL_RETRY_ROUND` | 2 | 全局失败名单递归重发轮数 |

### 租户选择

| 租户 | TENANT_ID |
| --- | --- |
| 国内 | `CN.JD.GROUP` |
| 泰国 | `TH.JD.GROUP` |
| 印尼 | `ID.JD.GROUP` |
| 赛夫 | `SF.JD.GROUP` |

---

## 使用指南

### 执行流程

```text
读取 ERP 名单 → 获取 Token → 并发限流发送 → 失败重试 → 输出结果
```

### 输出文件

执行完成后在 `output/` 目录下生成：

| 文件 | 说明 |
| --- | --- |
| `success.txt` | 发送成功的 ERP 列表 |
| `failed.txt` | 最终仍失败的 ERP 列表 |
| `send.log` | 详细运行日志 |

### ERP 名单格式

```text
# 以 # 开头的行为注释
# 每行一个 ERP，也可用逗号或空格分隔多个
zhangsan
lisi, wangwu
zhaoliu
```

---

## 技术栈

| 组件 | 用途 |
| --- | --- |
| [OkHttp 4](https://square.github.io/okhttp/) | HTTP 客户端 |
| [FastJSON](https://github.com/alibaba/fastjson) | JSON 序列化 / 反序列化 |
| [Guava](https://github.com/google/guava) | RateLimiter 限流控制 |
| [SLF4J](https://www.slf4j.org/) + [Logback](https://logback.qos.ch/) | 日志框架 |
| [Maven Shade Plugin](https://maven.apache.org/plugins/maven-shade-plugin/) | Fat JAR 打包 |

---

## 项目结构

```text
jdme-card-broadcast/
├── src/main/java/com/jd/me/broadcast/
│   ├── BatchSendMain.java      # 批量发送入口，多轮重试调度
│   ├── CardSender.java         # 卡片消息发送器，封装接口调用
│   ├── Config.java             # 集中配置（凭证、限流、卡片参数）
│   ├── HttpClientHolder.java   # 全局共享 OkHttpClient
│   ├── SendResult.java         # 发送结果封装
│   └── TokenClient.java        # Token 鉴权客户端，自动缓存与刷新
├── src/main/resources/
│   └── logback.xml             # 日志配置
├── erp_list.txt                # ERP 接收人名单（示例）
├── pom.xml                     # Maven 构建配置
└── README.md                   # 本文件
```

---

## 注意事项

- `Config.java` 中的 `APP_SECRET` 为敏感信息，部署前请替换为真实凭证，**切勿将真实密钥提交到公开仓库**
- 平台接口有 QPS 和分钟级限流，默认参数已预留安全 buffer，大规模发送时请关注日志中的限流提示
- 建议单批次不超过 5000 人，更大规模可分批执行

---

## 贡献

欢迎任何形式的贡献！

1. Fork 本仓库
2. 创建特性分支：`git checkout -b feature/amazing-feature`
3. 提交变更：`git commit -m 'feat: add amazing feature'`
4. 推送分支：`git push origin feature/amazing-feature`
5. 提交 Pull Request

---

## License

本项目基于 [MIT License](./LICENSE) 开源协议发布。

---

<div align="center">

由 [Friday Up](https://github.com/Friday-Up) 维护

**如果这个工具帮到了你，欢迎点一个 ⭐ Star 支持一下！**

</div>
