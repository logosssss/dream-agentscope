package com.zhu.admin.application.bot;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.zhu.common.exception.BusinessException;
import com.zhu.common.exception.ErrorCode;
import com.zhu.common.util.UtcTimes;
import com.zhu.ops.schedule.ScheduleTimes;
import com.zhu.readmodel.entity.bot.BotGroup;
import com.zhu.readmodel.entity.bot.BotPushSchedule;
import com.zhu.readmodel.entity.bot.BotRegistry;
import com.zhu.readmodel.entity.bot.BotUserBinding;
import com.zhu.readmodel.persistence.bot.BotGroupMapper;
import com.zhu.readmodel.persistence.bot.BotPushScheduleMapper;
import com.zhu.readmodel.persistence.bot.BotRegistryMapper;
import com.zhu.readmodel.persistence.bot.BotUserBindingMapper;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/** 管理端定时固定文本推送的登记/启停/查询。实际到点调度在 AdminBotPushScheduler。 */
@Service
@ConditionalOnProperty(name = "agentscope.distributed.mysql.enabled", havingValue = "true")
public class AdminBotPushScheduleService {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    private final BotPushScheduleMapper schedules;
    private final BotRegistryMapper registries;
    private final BotUserBindingMapper bindings;
    private final BotGroupMapper groups;

    public AdminBotPushScheduleService(
            BotPushScheduleMapper schedules,
            BotRegistryMapper registries,
            BotUserBindingMapper bindings,
            BotGroupMapper groups) {
        this.schedules = schedules;
        this.registries = registries;
        this.bindings = bindings;
        this.groups = groups;
    }

    public record ScheduleRequest(
            String scheduleId, String botId, String targetType, String targetId,
            String text, String mode, String prompt, String actorExternalUserId,
            String cronExpr, String timezone, Boolean enabled) {
    }

    public record ScheduleRow(
            String scheduleId, String botId, String tenantId, String targetType, String targetId,
            String text, String mode, String prompt, String actorExternalUserId,
            String cronExpr, String timezone, boolean enabled,
            String nextFireAt, String lastFireAt, String lastStatus, String lastError) {
    }

    public List<ScheduleRow> list() {
        return schedules.selectList(Wrappers.<BotPushSchedule>lambdaQuery()
                        .orderByDesc(BotPushSchedule::getId)
                        .last("LIMIT 200"))
                .stream().map(AdminBotPushScheduleService::row).toList();
    }

    /** 新增或更新一条定时；cron 按 timezone 解释，next_fire_at 存 UTC。 */
    public ScheduleRow save(ScheduleRequest request) {
        if (request == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "schedule is required");
        }
        String botId = trim(request.botId());
        String targetType = trim(request.targetType());
        String targetId = trim(request.targetId());
        String text = request.text() == null ? "" : request.text().trim();
        String mode = trim(request.mode());
        mode = mode == null ? "FIXED" : mode.toUpperCase();
        String prompt = request.prompt() == null ? null : request.prompt().trim();
        String actor = trim(request.actorExternalUserId());
        String cronExpr = trim(request.cronExpr());
        String timezone = trim(request.timezone());
        if (botId == null || targetType == null || targetId == null || cronExpr == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "botId、targetType、targetId、cronExpr 必填");
        }
        targetType = targetType.toLowerCase();
        if (!"single".equals(targetType) && !"group".equals(targetType)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "targetType 必须是 single 或 group");
        }
        if (!"FIXED".equals(mode) && !"AGENT".equals(mode)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "mode 必须是 FIXED 或 AGENT");
        }
        if ("FIXED".equals(mode) && text.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "固定文本模式 text 必填");
        }
        if ("AGENT".equals(mode) && (prompt == null || prompt.isBlank())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "搭子生成模式 prompt 必填");
        }
        timezone = timezone == null ? "Asia/Shanghai" : timezone;
        BotRegistry bot = registries.selectOne(Wrappers.<BotRegistry>lambdaQuery()
                .eq(BotRegistry::getBotId, botId));
        if (bot == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "bot not found");
        }
        if (!Boolean.TRUE.equals(bot.getEnabled())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "bot is disabled");
        }
        if (AdminBotService.isWeixinIlink(bot.getChannel())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "微信 ClawBot 通道不支持定时推送：只能在用户最近一条消息的上下文内回复");
        }
        BotGroup selectedGroup = null;
        if ("single".equals(targetType)) {
            Long count = bindings.selectCount(Wrappers.<BotUserBinding>lambdaQuery()
                    .eq(BotUserBinding::getBotId, botId)
                    .eq(BotUserBinding::getExternalUserId, targetId));
            if (count == null || count == 0) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "外部用户尚未绑定该 Bot");
            }
        } else {
            BotGroup group = groups.selectOne(Wrappers.<BotGroup>lambdaQuery()
                    .eq(BotGroup::getBotId, botId)
                    .eq(BotGroup::getExternalGroupId, targetId)
                    .eq(BotGroup::getEnabled, true));
            if (group == null) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "群不在白名单或未启用");
            }
            selectedGroup = group;
        }
        if ("AGENT".equals(mode)) {
            if ("single".equals(targetType)) {
                actor = targetId;
            } else {
                if (actor == null) {
                    actor = trim(selectedGroup.getDefaultActorExternalUserId());
                }
                if (actor == null) {
                    throw new BusinessException(
                            ErrorCode.BAD_REQUEST, "群生成推送需要选择归因用户（或在群白名单配置默认归因用户）");
                }
            }
            Long actorBound = bindings.selectCount(Wrappers.<BotUserBinding>lambdaQuery()
                    .eq(BotUserBinding::getBotId, botId)
                    .eq(BotUserBinding::getExternalUserId, actor));
            if (actorBound == null || actorBound == 0) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "归因用户尚未绑定该 Bot");
            }
        } else {
            actor = null;
        }
        ScheduleTimes.requireValidCron(cronExpr);
        ZoneId zone = ScheduleTimes.zone(timezone);
        LocalDateTime now = UtcTimes.now();
        LocalDateTime next = ScheduleTimes.nextCron(cronExpr, now, zone);
        boolean enabled = request.enabled() == null || request.enabled();
        String scheduleId = trim(request.scheduleId());
        if (scheduleId == null) {
            scheduleId = "bp-" + UUID.randomUUID();
        } else if (scheduleId.length() > 64) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "scheduleId 不超过 64 字符");
        }
        BotPushSchedule existing = schedules.selectOne(Wrappers.<BotPushSchedule>lambdaQuery()
                .eq(BotPushSchedule::getScheduleId, scheduleId));
        if (existing == null) {
            BotPushSchedule entity = new BotPushSchedule();
            entity.setScheduleId(scheduleId);
            entity.setBotId(botId);
            entity.setTenantId(bot.getTenantId());
            entity.setTargetType(targetType);
            entity.setTargetId(targetId);
            entity.setContent(text);
            entity.setMode(mode);
            entity.setPrompt(prompt);
            entity.setActorExternalUserId(actor);
            entity.setCronExpr(cronExpr);
            entity.setTimezone(timezone);
            entity.setEnabled(enabled);
            entity.setNextFireAt(next);
            schedules.insert(entity);
        } else {
            schedules.update(null, Wrappers.<BotPushSchedule>lambdaUpdate()
                    .eq(BotPushSchedule::getScheduleId, scheduleId)
                    .set(BotPushSchedule::getBotId, botId)
                    .set(BotPushSchedule::getTenantId, bot.getTenantId())
                    .set(BotPushSchedule::getTargetType, targetType)
                    .set(BotPushSchedule::getTargetId, targetId)
                    .set(BotPushSchedule::getContent, text)
                    .set(BotPushSchedule::getMode, mode)
                    .set(BotPushSchedule::getPrompt, prompt)
                    .set(BotPushSchedule::getActorExternalUserId, actor)
                    .set(BotPushSchedule::getCronExpr, cronExpr)
                    .set(BotPushSchedule::getTimezone, timezone)
                    .set(BotPushSchedule::getEnabled, enabled)
                    .set(BotPushSchedule::getNextFireAt, next));
        }
        return findRow(scheduleId);
    }

    public ScheduleRow setEnabled(String scheduleId, boolean enabled) {
        BotPushSchedule existing = schedules.selectOne(Wrappers.<BotPushSchedule>lambdaQuery()
                .eq(BotPushSchedule::getScheduleId, scheduleId));
        if (existing == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "push schedule not found");
        }
        LocalDateTime next = existing.getNextFireAt();
        if (enabled) {
            next = ScheduleTimes.nextCron(
                    existing.getCronExpr(), UtcTimes.now(),
                    ScheduleTimes.zone(existing.getTimezone()));
        }
        schedules.update(null, Wrappers.<BotPushSchedule>lambdaUpdate()
                .eq(BotPushSchedule::getScheduleId, scheduleId)
                .set(BotPushSchedule::getEnabled, enabled)
                .set(BotPushSchedule::getNextFireAt, next));
        return findRow(scheduleId);
    }

    public ScheduleRow findByScheduleId(String scheduleId) {
        return findRow(scheduleId);
    }

    private ScheduleRow findRow(String scheduleId) {
        BotPushSchedule row = schedules.selectOne(Wrappers.<BotPushSchedule>lambdaQuery()
                .eq(BotPushSchedule::getScheduleId, scheduleId));
        if (row == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "push schedule not found");
        }
        return row(row);
    }

    private static ScheduleRow row(BotPushSchedule row) {
        return new ScheduleRow(
                row.getScheduleId(),
                row.getBotId(),
                row.getTenantId(),
                row.getTargetType(),
                row.getTargetId(),
                row.getContent(),
                row.getMode() == null ? "FIXED" : row.getMode(),
                row.getPrompt(),
                row.getActorExternalUserId(),
                row.getCronExpr(),
                row.getTimezone(),
                Boolean.TRUE.equals(row.getEnabled()),
                time(row.getNextFireAt()),
                time(row.getLastFireAt()),
                row.getLastStatus(),
                row.getLastError());
    }

    private static String time(LocalDateTime value) {
        return value == null ? "" : value.format(TIME);
    }

    private static String trim(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
