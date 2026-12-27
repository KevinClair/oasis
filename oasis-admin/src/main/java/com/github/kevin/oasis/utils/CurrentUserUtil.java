package com.github.kevin.oasis.utils;

import com.github.kevin.oasis.common.BusinessException;
import com.github.kevin.oasis.common.ResponseStatusEnums;
import com.github.kevin.oasis.global.oauth.UserThreadLocal;
import com.github.kevin.oasis.models.base.UserInfo;
import org.springframework.util.StringUtils;

/**
 * 当前登录用户工具类。
 */
public final class CurrentUserUtil {

    private CurrentUserUtil() {
    }

    /**
     * 获取当前登录用户工号，用于 createBy/updateBy 审计字段。
     */
    public static String getCurrentUserId() {
        UserInfo userInfo = UserThreadLocal.getUserInfo();
        if (userInfo == null || !StringUtils.hasText(userInfo.getUserId())) {
            throw new BusinessException(ResponseStatusEnums.NEED_LOGIN.getCode(), "无法获取当前登录用户");
        }
        return userInfo.getUserId();
    }
}
