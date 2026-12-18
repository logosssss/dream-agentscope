package com.zhu.admin.infrastructure.persistence.auth;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhu.admin.infrastructure.persistence.entity.auth.AdminSession;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * admin_session 的访问。令牌只按摘要查，明文不参与 SQL。
 */
public interface AdminSessionMapper extends BaseMapper<AdminSession> {

    /** 按令牌摘要取一行。没有时返回 null。 */
    @Select("SELECT * FROM admin_session WHERE token_hash = #{tokenHash} LIMIT 1")
    AdminSession findByTokenHash(@Param("tokenHash") String tokenHash);

    /** 登出：把这一行作废，不物理删，便于以后看登录史。 */
    @Update("UPDATE admin_session SET revoked = 1 WHERE token_hash = #{tokenHash}")
    int revoke(@Param("tokenHash") String tokenHash);

    /** 清理过期会话。每次登录顺手清一次，不建定时任务。 */
    @Delete("DELETE FROM admin_session WHERE expires_at < #{before}")
    int purgeExpired(@Param("before") LocalDateTime before);
}
