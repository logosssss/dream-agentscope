package com.zhu.readmodel.persistence.bot;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhu.readmodel.entity.bot.BotBindCode;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Param;

/** bot_bind_code 访问；消费用条件更新保证一次性。 */
public interface BotBindCodeMapper extends BaseMapper<BotBindCode> {

    int consume(
            @Param("codeHash") String codeHash,
            @Param("tenantId") String tenantId,
            @Param("usedAt") LocalDateTime usedAt);
}
