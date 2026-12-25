package com.zhu.admin.application.bot;

import com.zhu.common.exception.BusinessException;
import com.zhu.common.util.UtcTimes;
import com.zhu.ops.schedule.ScheduleTimes;
import com.zhu.readmodel.entity.bot.BotPushSchedule;
import com.zhu.readmodel.persistence.bot.BotPushScheduleMapper;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 管理进程内的定时固定文本推送调度器。
 *
 * <p>先乐观锁推进 next_fire_at，再调用已验证的 pushBot；发布失败只记录 last_status/FAILED，
 * 下次触发已经推进，避免坏目标在每个扫描周期无限重试。</p>
 */
@Component
@ConditionalOnProperty(name = "agentscope.distributed.mysql.enabled", havingValue = "true")
public class AdminBotPushScheduler {

    private static final Logger log = Logger.getLogger(AdminBotPushScheduler.class.getName());
    private static final int BATCH = 20;

    private final BotPushScheduleMapper schedules;
    private final AdminBotPushLogService pushLogs;
    private final AdminBotPushGenerator generator;
    private final AtomicBoolean running = new AtomicBoolean(false);

    @Value("${agentscope.bot.push-schedule.enabled:true}")
    private boolean enabled = true;

    public AdminBotPushScheduler(
            BotPushScheduleMapper schedules,
            AdminBotPushLogService pushLogs,
            AdminBotPushGenerator generator) {
        this.schedules = schedules;
        this.pushLogs = pushLogs;
        this.generator = generator;
    }

    @Scheduled(
            fixedDelayString = "${agentscope.bot.push-schedule.interval-millis:15000}",
            initialDelayString = "${agentscope.bot.push-schedule.initial-delay-millis:15000}")
    public void scheduled() {
        if (!enabled || !running.compareAndSet(false, true)) {
            return;
        }
        try {
            int fired = runOnce();
            if (fired > 0) {
                log.info("bot push schedules fired: " + fired);
            }
        } catch (RuntimeException error) {
            log.warning("bot push schedule scan failed: " + error.getClass().getSimpleName());
        } finally {
            running.set(false);
        }
    }

    /** 公开给测试/运维；返回状态为 SUCCEEDED 的触发数。 */
    public int runOnce() {
        LocalDateTime now = UtcTimes.now();
        List<BotPushSchedule> due = schedules.findDue(now, BATCH);
        if (due == null || due.isEmpty()) {
            return 0;
        }
        int succeeded = 0;
        for (BotPushSchedule row : due) {
            LocalDateTime expected = row.getNextFireAt();
            if (expected == null) {
                continue;
            }
            LocalDateTime next;
            try {
                next = ScheduleTimes.nextCron(
                        row.getCronExpr(), now, ScheduleTimes.zone(row.getTimezone()));
            } catch (BusinessException error) {
                schedules.markFired(row.getId(), now, "FAILED", "INVALID_CRON");
                schedules.disable(row.getId());
                continue;
            }
            if (schedules.advance(row.getId(), expected, next) != 1) {
                continue;
            }
            String status;
            String errorCode = null;
            try {
                if ("AGENT".equalsIgnoreCase(row.getMode())) {
                    String generated;
                    String failureContent = row.getPrompt() == null ? row.getContent() : row.getPrompt();
                    try {
                        generated = generator.generate(row);
                    } catch (BusinessException error) {
                        pushLogs.recordScheduledFailure(row, failureContent, error.getMessage());
                        throw error;
                    } catch (RuntimeException error) {
                        pushLogs.recordScheduledFailure(
                                row, failureContent, error.getClass().getSimpleName());
                        throw error;
                    }
                    pushLogs.pushScheduled(row, generated);
                } else {
                    pushLogs.pushScheduled(row);
                }
                status = "SUCCEEDED";
            } catch (BusinessException error) {
                status = "FAILED";
                errorCode = truncate(error.getMessage());
            } catch (RuntimeException error) {
                status = "FAILED";
                errorCode = error.getClass().getSimpleName();
            }
            schedules.markFired(row.getId(), now, status, errorCode);
            if ("SUCCEEDED".equals(status)) {
                succeeded++;
            } else {
                log.warning("bot push schedule failed scheduleId=" + row.getScheduleId() + " error=" + errorCode);
            }
        }
        return succeeded;
    }

    private static String truncate(String value) {
        if (value == null) {
            return null;
        }
        return value.length() > 128 ? value.substring(0, 128) : value;
    }
}
