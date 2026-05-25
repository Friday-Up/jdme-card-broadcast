package com.jd.me.broadcast;

import com.google.common.util.concurrent.RateLimiter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 批量发送入口。
 *
 * 流程：
 * 1. 读 ERP 名单（去重 / 去空 / 忽略 # 注释）
 * 2. 启动一次 Token 预拉取，保证缓存可用
 * 3. 用 Guava RateLimiter 控制 QPS，固定线程池并发发送
 * 4. 每条消息允许 RETRY_TIMES 次重试，遇 token 过期主动 refresh 一次
 * 5. 整体一轮结束后，若仍有失败 ERP 则按 MAX_GLOBAL_RETRY_ROUND 进行下一轮
 * 6. 最终把成功 / 失败名单分别写到 output/ 下
 */
public class BatchSendMain {

    private static final Logger log = LoggerFactory.getLogger(BatchSendMain.class);

    public static void main(String[] args) throws Exception {
        long t0 = System.currentTimeMillis();

        // 1) 读名单
        Path erpPath = resolveErpFile(args);
        List<String> erpList = readErpList(erpPath);
        log.info("[Main] 读取到 {} 个 ERP（来自 {}）", erpList.size(), erpPath.toAbsolutePath());
        if (erpList.isEmpty()) {
            log.warn("[Main] ERP 名单为空，直接退出");
            return;
        }

        // 2) 准备 token & sender
        TokenClient tokenClient = new TokenClient();
        tokenClient.refresh(); // 预热一次，失败直接抛
        CardSender sender = new CardSender(tokenClient);

        // 3) 准备输出目录
        Files.createDirectories(Paths.get(Config.OUTPUT_DIR));

        // 4) 多轮发送
        Set<String> remaining = new LinkedHashSet<>(erpList);
        Set<String> allSuccess = new LinkedHashSet<>();
        for (int round = 1; round <= Config.MAX_GLOBAL_RETRY_ROUND + 1 && !remaining.isEmpty(); round++) {
            log.info("================ 第 {} 轮发送，待发 {} 人 ================", round, remaining.size());
            List<String> failed = sendOnce(sender, tokenClient, new ArrayList<>(remaining));
            // 本轮成功的人 = remaining - failed
            Set<String> roundSuccess = new LinkedHashSet<>(remaining);
            roundSuccess.removeAll(failed);
            allSuccess.addAll(roundSuccess);
            remaining = new LinkedHashSet<>(failed);

            if (!remaining.isEmpty() && round <= Config.MAX_GLOBAL_RETRY_ROUND) {
                log.info("[Main] 本轮失败 {} 人，等待 5 秒进入下一轮", remaining.size());
                Thread.sleep(5000);
            }
        }

        // 5) 落盘
        writeLines(Paths.get(Config.SUCCESS_FILE), allSuccess);
        writeLines(Paths.get(Config.FAILED_FILE),  remaining);

        long elapsedSec = (System.currentTimeMillis() - t0) / 1000;
        log.info("================ 全部结束，耗时 {} 秒 ================", elapsedSec);
        log.info("[Main] 成功 {} 人 -> {}", allSuccess.size(), Config.SUCCESS_FILE);
        log.info("[Main] 失败 {} 人 -> {}", remaining.size(),  Config.FAILED_FILE);
    }

    /**
     * 一轮发送：对入参 erpList 做并发限流发送，返回最终仍失败的 ERP 列表。
     */
    private static List<String> sendOnce(CardSender sender, TokenClient tokenClient, List<String> erpList) {
        ExecutorService executor = Executors.newFixedThreadPool(Config.THREAD_POOL_SIZE);
        RateLimiter rateLimiter = RateLimiter.create(Config.MAX_QPS);
        AtomicInteger requestsInMinute = new AtomicInteger();
        AtomicInteger successCnt = new AtomicInteger();
        AtomicInteger failureCnt = new AtomicInteger();
        ConcurrentLinkedQueue<String> failedErps = new ConcurrentLinkedQueue<>();

        long minuteWindowStart = System.currentTimeMillis();

        List<CompletableFuture<Void>> futures = new ArrayList<>(erpList.size());
        for (String erp : erpList) {
            CompletableFuture<Void> f = CompletableFuture.runAsync(() -> {
                try {
                    rateLimiter.acquire(); // 阻塞直到有许可
                    SendResult result = sendWithRetry(sender, tokenClient, erp);
                    int doneInMinute = requestsInMinute.incrementAndGet();

                    if (result.success) {
                        successCnt.incrementAndGet();
                        log.info("[OK]   erp={}, msgId={}", erp, result.cardMsgId);
                    } else {
                        failureCnt.incrementAndGet();
                        failedErps.add(erp);
                        log.warn("[FAIL] erp={}, err={}", erp, result.errorMsg);
                    }

                    // 分钟级限流：到 900 次时阻塞到下一分钟
                    if (doneInMinute >= Config.MAX_REQUESTS_PER_MINUTE) {
                        long elapsed = System.currentTimeMillis() - minuteWindowStart;
                        long sleep = 60_000L - (elapsed % 60_000L);
                        log.info("[Main] 到达分钟阈值，sleep {} ms", sleep);
                        Thread.sleep(sleep);
                        requestsInMinute.set(0);
                    }
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    failedErps.add(erp);
                    failureCnt.incrementAndGet();
                    log.warn("[INT]  erp={} 被中断", erp);
                } catch (Throwable t) {
                    failedErps.add(erp);
                    failureCnt.incrementAndGet();
                    log.error("[ERR]  erp={}, ex={}", erp, t.toString());
                }
            }, executor);
            futures.add(f);
        }

        // 等待全部
        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
        executor.shutdown();
        try {
            executor.awaitTermination(30, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }

        log.info("[Main] 本轮结束 success={}, fail={}", successCnt.get(), failureCnt.get());
        return new ArrayList<>(failedErps);
    }

    /**
     * 单条消息：尝试发送，遇到 token 过期主动刷新 1 次后再重试；其它失败按重试次数重试。
     */
    private static SendResult sendWithRetry(CardSender sender, TokenClient tokenClient, String erp) {
        SendResult last = null;
        boolean refreshed = false;

        for (int attempt = 0; attempt <= Config.RETRY_TIMES; attempt++) {
            SendResult r = sender.send(erp);
            if (r.success) {
                return r;
            }
            last = r;

            if (r.tokenExpired && !refreshed) {
                log.info("[Token] 检测到过期，主动 refresh 一次");
                try {
                    tokenClient.refresh();
                    refreshed = true;
                    // 立即重试一次（不计入重试次数）
                    SendResult r2 = sender.send(erp);
                    if (r2.success) return r2;
                    last = r2;
                } catch (IOException e) {
                    log.error("[Token] refresh 失败：{}", e.getMessage());
                }
            }

            // 退避重试
            if (attempt < Config.RETRY_TIMES) {
                long backoff = 500L * (1L << attempt); // 500ms, 1s, 2s ...
                try { Thread.sleep(backoff); } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        return last == null ? SendResult.fail("unknown") : last;
    }

    // ============ helpers ============

    private static Path resolveErpFile(String[] args) {
        if (args != null && args.length > 0 && args[0] != null && !args[0].isEmpty()) {
            return Paths.get(args[0]);
        }
        return Paths.get(Config.ERP_FILE);
    }

    private static List<String> readErpList(Path file) throws IOException {
        if (!Files.exists(file)) {
            throw new IOException("ERP 名单文件不存在：" + file.toAbsolutePath());
        }
        Set<String> set = new LinkedHashSet<>();
        for (String raw : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (raw == null) continue;
            String s = raw.trim();
            if (s.isEmpty() || s.startsWith("#")) continue;
            // 支持逗号分隔的同一行
            for (String erp : s.split("[,，\\s]+")) {
                if (!erp.isEmpty()) set.add(erp);
            }
        }
        return new ArrayList<>(set);
    }

    private static void writeLines(Path file, Iterable<String> lines) throws IOException {
        Files.createDirectories(file.getParent() == null ? Paths.get(".") : file.getParent());
        try (BufferedWriter w = Files.newBufferedWriter(file, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (String s : lines) {
                w.write(s);
                w.newLine();
            }
        }
    }
}