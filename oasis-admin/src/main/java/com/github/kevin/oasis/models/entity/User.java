package com.github.kevin.oasis.models.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 用户实体类
 */
@Data
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class User {

    /**
     * 主键ID
     */
    private Long id;

    /**
     * 用户工号
     */
    private String userId;

    /**
     * 用户账号
     */
    private String userAccount;

    /**
     * 用户名
     */
    private String userName;

    /**
     * 密码
     */
    private String password;

    /**
     * 密码是否已使用 BCrypt 加密
     */
    private Boolean isEncrypted;

    /**
     * 昵称
     */
    private String nickName;

    /**
     * 性别：1-男，2-女
     */
    private String userGender;

    /**
     * 邮箱
     */
    private String email;

    /**
     * 手机号
     */
    private String phone;

    /**
     * 状态：true-启用，false-禁用
     */
    private Boolean status;

    /**
     * 用户角色列表（角色编码数组）
     */
    private List<String> userRoles;

    /**
     * 创建人
     */
    private String createBy;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 更新人
     */
    private String updateBy;

    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
}

