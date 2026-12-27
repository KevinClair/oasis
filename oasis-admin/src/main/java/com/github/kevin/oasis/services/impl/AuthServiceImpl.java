package com.github.kevin.oasis.services.impl;

import com.github.kevin.oasis.common.BusinessException;
import com.github.kevin.oasis.common.ResponseStatusEnums;
import com.github.kevin.oasis.dao.UserDao;
import com.github.kevin.oasis.models.entity.User;
import com.github.kevin.oasis.models.vo.oauth.ChangePasswordRequest;
import com.github.kevin.oasis.models.vo.oauth.LoginRequest;
import com.github.kevin.oasis.models.vo.oauth.LoginResponse;
import com.github.kevin.oasis.models.vo.oauth.UserInfoResponse;
import com.github.kevin.oasis.services.AuthService;
import com.github.kevin.oasis.utils.BCryptUtil;
import com.github.kevin.oasis.utils.JwtTokenUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 认证服务实现类
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AuthServiceImpl implements AuthService {

    private final UserDao userDao;
    private final JwtTokenUtils jwtTokenUtils;

    @Override
    public LoginResponse login(LoginRequest request) {
        // 参数校验已通过@Valid注解在Controller层完成

        // 根据用户账号或工号查询用户（密码校验在内存中进行，使用 BCrypt）
        User user = userDao.selectByUserAccountOrUserId(request.getUser());

        // 如果查不到用户信息，返回登录异常
        if (user == null) {
            log.warn("登录失败：用户不存在, user={}", request.getUser());
            // 与密码错误返回同一文案，避免泄露账号是否存在。
            throw new BusinessException(ResponseStatusEnums.NEED_LOGIN.getCode(), "用户标识或密码错误");
        }

        // 已加密密码使用 BCrypt 校验；兼容尚未迁移的明文密码
        boolean encrypted = Boolean.TRUE.equals(user.getIsEncrypted());
        if (!matchesPassword(request.getPassword(), user)) {
            log.warn("登录失败：密码错误, user={}", request.getUser());
            throw new BusinessException(ResponseStatusEnums.NEED_LOGIN.getCode(), "用户标识或密码错误");
        }

        // 检查用户状态
        if (user.getStatus() != null && !user.getStatus()) {
            log.warn("登录失败：用户已被禁用, user={}, userId={}", request.getUser(), user.getUserId());
            throw new BusinessException(ResponseStatusEnums.FAIL.getCode(), "用户已被禁用");
        }

        // 旧明文密码在首次成功登录时升级为 BCrypt，升级失败则不签发 token
        if (!encrypted) {
            int updatedCount = userDao.upgradePassword(user.getId(), BCryptUtil.encode(request.getPassword()));
            if (updatedCount == 0) {
                log.warn("登录失败：旧密码升级失败, userId={}", user.getUserId());
                throw new BusinessException(ResponseStatusEnums.FAIL.getCode(), "密码升级失败，请重试");
            }
        }

        // 使用JwtTokenUtils生成token
        // rememberMe为true时，token有效期为7天，否则为1天
        // JWT中存储用户工号（user_id）而不是主键id
        String token = jwtTokenUtils.generateToken(
                user.getUserId(),  // 存储用户工号
                user.getUserName(),
                request.getRememberMe()
        );

        // 构建完整的响应对象
        LoginResponse response = LoginResponse.builder()
                .id(user.getId())
                .userId(user.getUserId())
                .userAccount(user.getUserAccount())
                .userName(user.getUserName())
                .email(user.getEmail())
                .phone(user.getPhone())
                .token(token)
                .build();

        log.info("用户登录成功：userId={}, userAccount={}, userName={}, rememberMe={}",
                user.getUserId(), user.getUserAccount(), user.getUserName(), request.getRememberMe());

        return response;
    }

    @Override
    public UserInfoResponse getUserInfo(String userId) {
        // 根据用户工号查询用户信息
        User user = userDao.selectByUserAccountOrUserId(userId);

        // 如果查不到用户信息，抛出异常
        if (user == null) {
            log.warn("查询用户信息失败：用户不存在, userId={}", userId);
            throw new BusinessException(ResponseStatusEnums.PARAM_ERROR.getCode(), "用户不存在");
        }

        // 检查用户状态
        if (user.getStatus() != null && !user.getStatus()) {
            log.warn("查询用户信息失败：用户已被禁用, userId={}", userId);
            throw new BusinessException(ResponseStatusEnums.FAIL.getCode(), "用户已被禁用");
        }

        // 构建用户详细信息响应
        UserInfoResponse response = UserInfoResponse.builder()
                .id(user.getId())
                .userId(user.getUserId())
                .userAccount(user.getUserAccount())
                .userName(user.getUserName())
                .email(user.getEmail())
                .phone(user.getPhone())
                .status(user.getStatus() != null && user.getStatus() ? 1 : 0)
                .createTime(user.getCreateTime())
                .updateTime(user.getUpdateTime())
                .build();

        log.info("查询用户信息成功：id={}, userId={}, userName={}", user.getId(), user.getUserId(), user.getUserName());

        return response;
    }

    @Override
    public boolean changePassword(ChangePasswordRequest request) {
        log.info("修改密码：userAccount={}", request.getUserAccount());

        // 先查询用户，在内存中使用 BCrypt 校验旧密码
        User user = userDao.selectByUserAccountOrUserId(request.getUserAccount());
        if (user == null) {
            log.warn("修改密码失败：用户账号不存在, userAccount={}", request.getUserAccount());
            throw new BusinessException(ResponseStatusEnums.FAIL.getCode(), "用户账号或旧密码错误");
        }

        if (!matchesPassword(request.getOldPassword(), user)) {
            log.warn("修改密码失败：旧密码错误, userAccount={}", request.getUserAccount());
            throw new BusinessException(ResponseStatusEnums.FAIL.getCode(), "用户账号或旧密码错误");
        }

        // 使用 BCrypt 加密新密码后更新
        String encodedNewPassword = BCryptUtil.encode(request.getNewPassword());
        int updatedCount = userDao.updatePassword(request.getUserAccount(), encodedNewPassword);
        if (updatedCount == 0) {
            log.warn("修改密码失败：更新失败, userAccount={}", request.getUserAccount());
            throw new BusinessException(ResponseStatusEnums.FAIL.getCode(), "修改密码失败");
        }

        log.info("修改密码成功：userAccount={}", request.getUserAccount());

        return true;
    }

    private boolean matchesPassword(String rawPassword, User user) {
        if (Boolean.TRUE.equals(user.getIsEncrypted())) {
            return BCryptUtil.matches(rawPassword, user.getPassword());
        }
        return rawPassword != null && rawPassword.equals(user.getPassword());
    }
}
