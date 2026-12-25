package com.zhu.readmodel.persistence.bot;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhu.readmodel.entity.bot.BotUserBinding;

/** bot_user_binding 访问。唯一键 (bot_id, external_user_id) 由数据库约束兜底。 */
public interface BotUserBindingMapper extends BaseMapper<BotUserBinding> {
}
