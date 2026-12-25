package com.zhu.readmodel.persistence.bot;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhu.readmodel.entity.bot.BotPushSchedule;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Param;

/** bot_push_schedule 访问：到期查询、乐观推进、写回触发结果。 */
public interface BotPushScheduleMapper extends BaseMapper<BotPushSchedule> {

    List<BotPushSchedule> findDue(@Param("now") LocalDateTime now, @Param("limit") int limit);

    int advance(
            @Param("id") Long id,
            @Param("expected") LocalDateTime expected,
            @Param("next") LocalDateTime next);

    int markFired(
            @Param("id") Long id,
            @Param("firedAt") LocalDateTime firedAt,
            @Param("status") String status,
            @Param("error") String error);

    int disable(@Param("id") Long id);
}
