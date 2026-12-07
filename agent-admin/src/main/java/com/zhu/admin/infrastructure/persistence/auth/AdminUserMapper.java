package com.zhu.admin.infrastructure.persistence.auth;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhu.admin.infrastructure.persistence.entity.auth.AdminUser;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * admin_user 的访问。登录按登录名取一行，成功后回填上次登录时间。
 */
public interface AdminUserMapper extends BaseMapper<AdminUser> {

    /** 按登录名取一行。没有时返回 null。 */
    @Select("SELECT * FROM admin_user WHERE username = #{username} LIMIT 1")
    AdminUser findByUsername(@Param("username") String username);

    /** 回填上次登录成功时间。 */
    @Update("UPDATE admin_user SET last_login_at = #{at} WHERE id = #{id}")
    int touchLastLogin(@Param("id") Long id, @Param("at") LocalDateTime at);
}
