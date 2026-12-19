package com.zhu.access.infrastructure.persistence.retrieval;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhu.access.infrastructure.persistence.entity.retrieval.KbRetrievalTrace;

/**
 * kb_retrieval_trace 的访问。插入与按所有者查询走 MyBatis-Plus 的条件构造，不写 SQL。
 */
public interface KbRetrievalTraceMapper extends BaseMapper<KbRetrievalTrace> {
}
