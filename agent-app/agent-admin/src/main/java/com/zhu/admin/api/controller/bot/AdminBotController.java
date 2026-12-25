package com.zhu.admin.api.controller.bot;

import com.zhu.admin.application.bot.AdminBotService;
import com.zhu.admin.application.bot.AdminBotService.BindingRow;
import com.zhu.admin.application.bot.AdminBotService.BotRequest;
import com.zhu.admin.application.bot.AdminBotService.BotRow;
import com.zhu.admin.application.bot.AdminBotService.GroupRequest;
import com.zhu.admin.application.bot.AdminBotService.GroupRow;
import com.zhu.admin.application.bot.AdminBotService.PushRequest;
import com.zhu.admin.application.bot.AdminBotService.PushResult;
import com.zhu.admin.application.bot.AdminBotPushScheduleService;
import com.zhu.admin.application.bot.AdminBotPushScheduleService.ScheduleRequest;
import com.zhu.admin.application.bot.AdminBotPushScheduleService.ScheduleRow;
import com.zhu.admin.application.bot.AdminBotPushLogService;
import com.zhu.admin.application.bot.AdminBotPushLogService.PushLogRow;
import com.zhu.admin.application.bot.AdminBotService.PushPartStatus;
import com.zhu.common.dto.ApiResult;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 管理端 Bot 配置、外部用户绑定与群白名单。 */
@RestController
@ConditionalOnProperty(name = "agentscope.distributed.mysql.enabled", havingValue = "true")
public class AdminBotController {

    private final AdminBotService bots;
    private final AdminBotPushScheduleService pushSchedules;
    private final AdminBotPushLogService pushLogs;

    public AdminBotController(
            AdminBotService bots,
            AdminBotPushScheduleService pushSchedules,
            AdminBotPushLogService pushLogs) {
        this.bots = bots;
        this.pushSchedules = pushSchedules;
        this.pushLogs = pushLogs;
    }

    @GetMapping("/api/admin/bots")
    public ApiResult<List<BotRow>> listBots() {
        return ApiResult.ok(bots.listBots());
    }

    @PostMapping("/api/admin/bots")
    public ApiResult<BotRow> saveBot(@RequestBody BotRequest request) {
        return ApiResult.ok(bots.saveBot(request));
    }

    @PostMapping("/api/admin/bots/{botId}/enable")
    public ApiResult<Boolean> enable(@PathVariable String botId) {
        return ApiResult.ok(bots.setBotEnabled(botId, true));
    }

    @PostMapping("/api/admin/bots/{botId}/disable")
    public ApiResult<Boolean> disable(@PathVariable String botId) {
        return ApiResult.ok(bots.setBotEnabled(botId, false));
    }

    @GetMapping("/api/admin/bot-bindings")
    public ApiResult<List<BindingRow>> bindings(
            @RequestParam(required = false) String tenantId,
            @RequestParam(required = false) String botId) {
        return ApiResult.ok(bots.listBindings(tenantId, botId));
    }

    @DeleteMapping("/api/admin/bot-bindings/{id}")
    public ApiResult<Boolean> unbind(@PathVariable long id) {
        return ApiResult.ok(bots.deleteBinding(id));
    }

    @GetMapping("/api/admin/bot-groups")
    public ApiResult<List<GroupRow>> groups(@RequestParam(required = false) String botId) {
        return ApiResult.ok(bots.listGroups(botId));
    }

    @PostMapping("/api/admin/bot-groups")
    public ApiResult<GroupRow> saveGroup(@RequestBody GroupRequest request) {
        return ApiResult.ok(bots.saveGroup(request));
    }

    @PostMapping("/api/admin/bot-groups/{id}/enable")
    public ApiResult<Boolean> enableGroup(@PathVariable long id) {
        return ApiResult.ok(bots.setGroupEnabled(id, true));
    }

    @PostMapping("/api/admin/bot-groups/{id}/disable")
    public ApiResult<Boolean> disableGroup(@PathVariable long id) {
        return ApiResult.ok(bots.setGroupEnabled(id, false));
    }

    @PostMapping("/api/admin/bot-push")
    public ApiResult<PushResult> push(@RequestBody PushRequest request) {
        return ApiResult.ok(pushLogs.pushManual(request));
    }

    @GetMapping("/api/admin/bot-push-logs")
    public ApiResult<List<PushLogRow>> pushLogs() {
        return ApiResult.ok(pushLogs.list());
    }

    @PostMapping("/api/admin/bot-push-logs/{id}/retry")
    public ApiResult<PushResult> retryPushLog(@PathVariable long id) {
        return ApiResult.ok(pushLogs.retry(id));
    }

    @GetMapping("/api/admin/bot-push-logs/{pushKey}/delivery")
    public ApiResult<List<PushPartStatus>> pushDelivery(@PathVariable String pushKey) {
        return ApiResult.ok(pushLogs.deliveryStatus(pushKey));
    }

    @GetMapping("/api/admin/bot-push-schedules")
    public ApiResult<List<ScheduleRow>> pushSchedules() {
        return ApiResult.ok(pushSchedules.list());
    }

    @PostMapping("/api/admin/bot-push-schedules")
    public ApiResult<ScheduleRow> savePushSchedule(@RequestBody ScheduleRequest request) {
        return ApiResult.ok(pushSchedules.save(request));
    }

    @PostMapping("/api/admin/bot-push-schedules/{scheduleId}/enable")
    public ApiResult<ScheduleRow> enablePushSchedule(@PathVariable String scheduleId) {
        return ApiResult.ok(pushSchedules.setEnabled(scheduleId, true));
    }

    @PostMapping("/api/admin/bot-push-schedules/{scheduleId}/disable")
    public ApiResult<ScheduleRow> disablePushSchedule(@PathVariable String scheduleId) {
        return ApiResult.ok(pushSchedules.setEnabled(scheduleId, false));
    }
}
