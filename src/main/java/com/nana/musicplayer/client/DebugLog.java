package com.nana.musicplayer.client;

import com.nana.musicplayer.NanaMusicPlayer;
import com.nana.musicplayer.config.MusicPlayerConfig;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * 调试日志开关：开启时模组以 DEBUG 级别记录日志，最近的日志行保存在
 * 小型环形缓冲区中供设置页显示。关闭时提高日志级别，不再额外记录；
 * 这里不会修改磁盘上的日志文件。
 */
public final class DebugLog {
    private static final String LOGGER_NAME = "com.nana.musicplayer";
    private static final int MAX_LINES = 200;
    private static final SimpleDateFormat TIME = new SimpleDateFormat("HH:mm:ss");

    private static final ArrayDeque<String> LINES = new ArrayDeque<>();
    private static boolean installed;

    private DebugLog() {
    }

    /** 是否开启详细日志。 */
    public static boolean enabled() {
        return MusicPlayerConfig.debugLogEnabled();
    }

    /** 设置开关并立即应用到 log4j 级别。 */
    public static void setEnabled(boolean enabled) {
        MusicPlayerConfig.setDebugLogEnabled(enabled);
        applyLevel();
    }

    /** 安装一次环形缓冲区 appender（在客户端初始化时调用）。 */
    public static void init() {
        if (installed) {
            return;
        }
        installed = true;
        try {
            LoggerContext context = (LoggerContext) LogManager.getContext(false);
            Configuration configuration = context.getConfiguration();
            AbstractAppender appender = new AbstractAppender("NanaMusicRing", null, null, false) {
                @Override
                public void append(LogEvent event) {
                    if (!MusicPlayerConfig.debugLogEnabled()) {
                        return;
                    }
                    String logger = event.getLoggerName();
                    if (logger == null || !logger.startsWith(LOGGER_NAME)) {
                        return;   // 原版 / 其他模组的日志不会进入此页面
                    }
                    String message = event.getMessage() == null
                            ? "" : event.getMessage().getFormattedMessage();
                    String line = TIME.format(new Date(event.getTimeMillis()))
                            + "  " + event.getLevel().name() + "  " + message;
                    if (line.length() > 220) {
                        line = line.substring(0, 220) + "…";
                    }
                    synchronized (LINES) {
                        LINES.addLast(line);
                        while (LINES.size() > MAX_LINES) {
                            LINES.removeFirst();
                        }
                    }
                }
            };
            appender.start();
            LoggerConfig loggerConfig = configuration.getLoggerConfig(LOGGER_NAME);
            loggerConfig.addAppender(appender, Level.ALL, null);
            context.updateLoggers();
        } catch (Throwable error) {
            NanaMusicPlayer.LOGGER.warn("[music] debug log appender unavailable", error);
        }
        applyLevel();
    }

    /** 最近捕获的日志行，按时间从旧到新排列。 */
    public static List<String> recent(int count) {
        synchronized (LINES) {
            List<String> all = new ArrayList<>(LINES);
            int from = Math.max(0, all.size() - Math.max(0, count));
            return all.subList(from, all.size());
        }
    }

    /** 仅清空显示缓冲区（不修改真实日志文件）。 */
    public static void clear() {
        synchronized (LINES) {
            LINES.clear();
        }
    }

    private static void applyLevel() {
        try {
            LoggerContext context = (LoggerContext) LogManager.getContext(false);
            Configuration configuration = context.getConfiguration();
            LoggerConfig loggerConfig = configuration.getLoggerConfig(LOGGER_NAME);
            if (!LOGGER_NAME.equals(loggerConfig.getName())) {
                // 模组没有显式日志配置：创建一个，而不是修改 root 配置。
                configuration.addLogger(LOGGER_NAME,
                        new LoggerConfig(LOGGER_NAME,
                                MusicPlayerConfig.debugLogEnabled() ? Level.DEBUG : Level.WARN, true));
            } else {
                loggerConfig.setLevel(MusicPlayerConfig.debugLogEnabled() ? Level.DEBUG : Level.WARN);
            }
            context.updateLoggers();
        } catch (Throwable ignored) {
            // 日志仍可正常工作，只是不受该开关控制。
        }
    }
}
