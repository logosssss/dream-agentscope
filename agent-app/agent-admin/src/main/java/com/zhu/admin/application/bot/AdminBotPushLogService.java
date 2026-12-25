package com.zhu.admin.application.bot;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.zhu.admin.application.bot.AdminBotService.PushRequest;
import com.zhu.admin.application.bot.AdminBotService.PushResult;
import com.zhu.common.exception.BusinessException;
import com.zhu.common.exception.ErrorCode;
import com.zhu.common.util.UtcTimes;
import com.zhu.readmodel.entity.bot.BotPushLog;
import com.zhu.readmodel.entity.bot.BotPushSchedule;
import com.zhu.readmodel.entity.bot.BotRegistry;
import com.zhu.readmodel.persistence.bot.BotPushLogMapper;
import com.zhu.readmodel.persistence.bot.BotRegistryMapper;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/** 主动推送流水：手动、定时、重试统一经过这里，记录 Koishi 入口接收/拒绝结果。 */
@Service
@ConditionalOnProperty(name = "agentscope.distributed.mysql.enabled", havingValue = "true")
public class AdminBotPushLogService {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    private final BotPushLogMapper logs;
    private final AdminBotService bots;
    private final BotRegistryMapper registries;

    public AdminBotPushLogService(
            BotPushLogMapper logs, AdminBotService bots, BotRegistryMapper registries) {
        this.logs = logs;
        this.bots = bots;
        this.registries = registries;
    }

    public record PushLogRow(
            Long id, String pushKey, String botId, String tenantId, String targetType, String targetId,
            String content, String source, String scheduleId, boolean accepted, String status,
            String errorMessage, String createdAt) {
    }

    public PushResult pushManual(PushRequest request) {
        return execute(request, "MANUAL", null);
    }

    public PushResult pushScheduled(BotPushSchedule schedule) {
        return pushScheduled(schedule, schedule.getContent());
    }

    public PushResult pushScheduled(BotPushSchedule schedule, String content) {
        return execute(new PushRequest(
                schedule.getBotId(), schedule.getTargetType(), schedule.getTargetId(), content),
                "SCHEDULE", schedule.getScheduleId());
    }

    /** 生成阶段失败（模型不可用/空回复等）也记一条推送流水，便于管理端看到失败原因。 */
    public void recordScheduledFailure(BotPushSchedule schedule, String content, String errorMessage) {
        BotPushLog log = new BotPushLog();
        log.setBotId(schedule.getBotId());
        log.setTargetType(schedule.getTargetType());
        log.setTargetId(schedule.getTargetId());
        log.setContent(content == null ? "" : content);
        log.setSource("SCHEDULE");
        log.setScheduleId(schedule.getScheduleId());
        log.setAccepted(false);
        log.setStatus("FAILED");
        log.setErrorMessage(truncate(errorMessage, 255));
        log.setCreatedAt(UtcTimes.nowMillis());
        BotRegistry bot = registries.selectOne(Wrappers.<BotRegistry>lambdaQuery()
                .eq(BotRegistry::getBotId, schedule.getBotId()));
        if (bot != null) {
            log.setTenantId(bot.getTenantId());
        }
        logs.insert(log);
    }

    public PushResult retry(long logId) {
        BotPushLog row = logs.selectById(logId);
        if (row == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "push log not found");
        }
        return execute(
                new PushRequest(row.getBotId(), row.getTargetType(), row.getTargetId(), row.getContent()),
                "RETRY", row.getScheduleId());
    }

    private PushResult execute(PushRequest request, String source, String scheduleId) {
        BotPushLog log = new BotPushLog();
        String botId = request == null ? null : trim(request.botId());
        String targetType = request == null ? null : trim(request.targetType());
        String targetId = request == null ? null : trim(request.targetId());
        String text = request == null || request.text() == null ? "" : request.text();
        log.setBotId(botId == null ? "" : botId);
        log.setTargetType(targetType == null ? "" : targetType.toLowerCase());
        log.setTargetId(targetId == null ? "" : targetId);
        log.setContent(text);
        log.setSource(source);
        log.setScheduleId(scheduleId);
        if (botId != null) {
            BotRegistry bot = registries.selectOne(Wrappers.<BotRegistry>lambdaQuery()
                    .eq(BotRegistry::getBotId, botId));
            if (bot != null) {
                log.setTenantId(bot.getTenantId());
            }
        }
        log.setCreatedAt(UtcTimes.nowMillis());
        try {
            PushResult result = bots.pushBot(request);
            log.setPushKey(result.pushKey());
            log.setAccepted(true);
            log.setStatus("ACCEPTED");
            logs.insert(log);
            return result;
        } catch (RuntimeException error) {
            log.setAccepted(false);
            log.setStatus("FAILED");
            log.setErrorMessage(truncate(error.getMessage(), 255));
            logs.insert(log);
            throw error;
        }
    }

    public List<PushLogRow> list() {
        return logs.selectList(Wrappers.<BotPushLog>lambdaQuery()
                        .orderByDesc(BotPushLog::getId)
                        .last("LIMIT 100"))
                .stream().map(AdminBotPushLogService::row).toList();
    }

    /** 用 push_key 查 Koishi outbox 的实际出站状态（SENT / DEAD / 重试次数 / error_code）。 */
    public List<AdminBotService.PushPartStatus> deliveryStatus(String pushKey) {
        if (pushKey == null || pushKey.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "pushKey 必填");
        }
        BotPushLog row = logs.selectOne(Wrappers.<BotPushLog>lambdaQuery()
                .eq(BotPushLog::getPushKey, pushKey)
                .orderByDesc(BotPushLog::getId)
                .last("LIMIT 1"));
        if (row == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "push log not found");
        }
        return bots.queryPushStatus(row.getBotId(), pushKey);
    }

    private static PushLogRow row(BotPushLog row) {
        return new PushLogRow(
                row.getId(), row.getPushKey(), row.getBotId(), row.getTenantId(),
                row.getTargetType(), row.getTargetId(), row.getContent(), row.getSource(),
                row.getScheduleId(), Boolean.TRUE.equals(row.getAccepted()), row.getStatus(),
                row.getErrorMessage(),
                row.getCreatedAt() == null ? "" : row.getCreatedAt().format(TIME));
    }

    private static String trim(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() > max ? value.substring(0, max) : value;
    }
}
