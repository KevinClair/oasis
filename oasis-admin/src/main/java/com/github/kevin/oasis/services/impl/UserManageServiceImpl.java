package com.github.kevin.oasis.services.impl;

import com.github.kevin.oasis.common.BusinessException;
import com.github.kevin.oasis.common.ResponseStatusEnums;
import com.github.kevin.oasis.dao.RoleDao;
import com.github.kevin.oasis.dao.UserDao;
import com.github.kevin.oasis.dao.UserRoleDao;
import com.github.kevin.oasis.models.entity.Role;
import com.github.kevin.oasis.models.entity.User;
import com.github.kevin.oasis.models.entity.UserRole;
import com.github.kevin.oasis.models.vo.systemManage.*;
import com.github.kevin.oasis.services.UserManageService;
import com.github.kevin.oasis.utils.BCryptUtil;
import com.github.kevin.oasis.utils.CurrentUserUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 用户管理服务实现类
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class UserManageServiceImpl implements UserManageService {

    private final UserDao userDao;
    private final UserRoleDao userRoleDao;
    private final RoleDao roleDao;

    @Override
    public UserListResponse getUserList(UserListRequest request) {
        log.info("查询用户列表，参数：{}", request);

        // 计算分页参数
        int offset = 0;
        if (request.getCurrent() != null && request.getSize() != null) {
            offset = (request.getCurrent() - 1) * request.getSize();
        }
        request.setCurrent(offset);

        // 查询用户列表
        List<User> userList = userDao.selectUserList(request);

        // 查询总数
        Long total = userDao.countUserList(request);

        // 转换为VO
        List<UserVO> userVOList = userList.stream().map(user -> {
            // 从关联表查询用户的角色ID列表（只查询启用的角色）
            List<Long> roleIds = userRoleDao.selectRoleIdsByUserId(user.getUserId());

            // 查询角色编码列表
            List<String> roleCodes = new ArrayList<>();
            if (roleIds != null && !roleIds.isEmpty()) {
                for (Long roleId : roleIds) {
                    Role role = roleDao.selectById(roleId);
                    if (role != null && role.getRoleCode() != null) {
                        roleCodes.add(role.getRoleCode());
                    }
                }
            }

            return UserVO.builder()
                    .id(user.getId())
                    .userId(user.getUserId())
                    .userAccount(user.getUserAccount())
                    .userName(user.getUserName())
                    .nickName(user.getNickName())
                    .userGender(user.getUserGender())
                    .userPhone(user.getPhone())
                    .userEmail(user.getEmail())
                    .status(user.getStatus())
                    .userRoles(roleCodes)
                    .createBy(user.getCreateBy())
                    .createTime(user.getCreateTime())
                    .updateBy(user.getUpdateBy())
                    .updateTime(user.getUpdateTime())
                    .build();
        }).collect(Collectors.toList());

        // 构建响应
        UserListResponse response = UserListResponse.builder()
                .current(request.getCurrent() / request.getSize() + 1)
                .size(request.getSize())
                .total(total)
                .records(userVOList)
                .build();

        log.info("查询用户列表成功，总数：{}，当前页：{}，每页大小：{}", total, response.getCurrent(), response.getSize());

        return response;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int deleteUsers(UserDeleteRequest request) {
        log.info("删除用户，参数：{}", request);

        if (request.getIds() == null || request.getIds().isEmpty()) {
            log.warn("删除用户失败：用户ID列表为空");
            return 0;
        }

        // 先查询要删除的用户，获取用户工号列表
        List<String> userIds = new ArrayList<>();
        for (Long id : request.getIds()) {
            User user = userDao.selectById(id);
            if (user != null && user.getUserId() != null) {
                userIds.add(user.getUserId());
            }
        }

        // 删除用户角色关联
        if (!userIds.isEmpty()) {
            int deletedRelationCount = userRoleDao.deleteByUserIds(userIds);
            log.info("删除用户角色关联成功，删除数量：{}", deletedRelationCount);
        }

        // 批量删除用户
        int deletedCount = userDao.deleteUsersByIds(request.getIds());

        log.info("删除用户成功，删除数量：{}", deletedCount);

        return deletedCount;
    }

    @Override
    public int toggleUserStatus(UserToggleStatusRequest request) {
        log.info("切换用户状态，参数：{}", request);

        if (request.getIds() == null || request.getIds().isEmpty()) {
            log.warn("切换用户状态失败：用户ID列表为空");
            return 0;
        }

        // 批量切换用户状态
        int updatedCount = userDao.toggleUserStatus(request.getIds());

        log.info("切换用户状态成功，更新数量：{}", updatedCount);

        return updatedCount;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long saveUser(UserSaveRequest request) {
        log.info("保存用户，参数：{}", request);

        String currentUserId = CurrentUserUtil.getCurrentUserId();

        if (request.getId() == null) {
            // 新增用户
            if (!StringUtils.hasText(request.getPassword())) {
                throw new BusinessException(ResponseStatusEnums.FAIL.getCode(), "新增用户时密码不能为空");
            }

            // 检查用户账号是否已存在
            if (StringUtils.hasText(request.getUserAccount())) {
                User existingUser = userDao.selectByUserAccountOrUserId(request.getUserAccount());
                if (existingUser != null) {
                    throw new BusinessException(ResponseStatusEnums.FAIL.getCode(), "用户账号已存在");
                }
            }

            // 检查工号是否已存在
            if (StringUtils.hasText(request.getUserId())) {
                User existingUser = userDao.selectByUserAccountOrUserId(request.getUserId());
                if (existingUser != null) {
                    throw new BusinessException(ResponseStatusEnums.FAIL.getCode(), "用户工号已存在");
                }
            }

            User user = User.builder()
                    .userId(request.getUserId())
                    .userAccount(request.getUserAccount())
                    .userName(request.getUserName())
                    .password(BCryptUtil.encode(request.getPassword()))
                    .isEncrypted(true)
                    .nickName(request.getNickName())
                    .userGender(request.getUserGender())
                    .email(request.getEmail())
                    .phone(request.getPhone())
                    .status(request.getStatus() != null ? request.getStatus() : true)
                    .createBy(currentUserId)
                    .updateBy(currentUserId)
                    .build();

            userDao.insert(user);

            // 保存用户角色关联
            saveUserRoles(user.getUserId(), request.getUserRoles());

            log.info("新增用户成功，用户ID：{}，工号：{}", user.getId(), user.getUserId());
            return user.getId();
        } else {
            // 编辑用户
            User user = userDao.selectById(request.getId());
            if (user == null) {
                throw new BusinessException(ResponseStatusEnums.FAIL.getCode(), "用户不存在");
            }

            // 检查用户账号是否被其他用户使用
            if (StringUtils.hasText(request.getUserAccount())) {
                User existingUser = userDao.selectByUserAccountOrUserId(request.getUserAccount());
                if (existingUser != null && !existingUser.getId().equals(request.getId())) {
                    throw new BusinessException(ResponseStatusEnums.FAIL.getCode(), "用户账号已存在");
                }
            }

            // 注意：编辑用户时不允许修改工号（userId）
            user.setUserAccount(request.getUserAccount());
            user.setUserName(request.getUserName());
            if (StringUtils.hasText(request.getPassword())) {
                user.setPassword(BCryptUtil.encode(request.getPassword()));
                user.setIsEncrypted(true);
            }
            user.setNickName(request.getNickName());
            user.setUserGender(request.getUserGender());
            user.setEmail(request.getEmail());
            user.setPhone(request.getPhone());
            user.setStatus(request.getStatus());
            user.setUpdateBy(currentUserId);

            userDao.update(user);

            // 更新用户角色关联（先删除后新增）
            userRoleDao.deleteByUserId(user.getUserId());
            saveUserRoles(user.getUserId(), request.getUserRoles());

            log.info("更新用户成功，用户ID：{}，工号：{}", user.getId(), user.getUserId());
            return user.getId();
        }
    }

    /**
     * 保存用户角色关联
     */
    private void saveUserRoles(String userId, List<String> roleCodes) {
        if (roleCodes == null || roleCodes.isEmpty()) {
            log.info("用户没有分配角色，userId={}", userId);
            return;
        }

        String currentUserId = CurrentUserUtil.getCurrentUserId();

        // 根据角色编码查询角色ID
        List<UserRole> userRoleList = new ArrayList<>();
        for (String roleCode : roleCodes) {
            Role role = roleDao.selectByRoleCode(roleCode);
            if (role != null) {
                UserRole userRole = UserRole.builder()
                        .userId(userId)
                        .roleId(role.getId())
                        .createBy(currentUserId)
                        .build();
                userRoleList.add(userRole);
            } else {
                log.warn("角色不存在，roleCode={}", roleCode);
            }
        }

        if (!userRoleList.isEmpty()) {
            userRoleDao.batchInsert(userRoleList);
            log.info("保存用户角色关联成功，userId={}，角色数量={}", userId, userRoleList.size());
        }
    }

    @Override
    public UserVO getUserById(Long id) {
        log.info("查询用户详情，用户ID：{}", id);

        User user = userDao.selectById(id);
        if (user == null) {
            throw new BusinessException(ResponseStatusEnums.FAIL.getCode(), "用户不存在");
        }

        // 从关联表查询用户的所有角色ID列表（包括禁用的角色，用于编辑时回显）
        List<Long> roleIds = userRoleDao.selectAllRoleIdsByUserId(user.getUserId());

        // 查询角色编码列表
        List<String> roleCodes = new ArrayList<>();
        if (roleIds != null && !roleIds.isEmpty()) {
            for (Long roleId : roleIds) {
                Role role = roleDao.selectById(roleId);
                if (role != null && role.getRoleCode() != null) {
                    roleCodes.add(role.getRoleCode());
                }
            }
        }

        UserVO userVO = UserVO.builder()
                .id(user.getId())
                .userId(user.getUserId())
                .userAccount(user.getUserAccount())
                .userName(user.getUserName())
                .nickName(user.getNickName())
                .userGender(user.getUserGender())
                .userPhone(user.getPhone())
                .userEmail(user.getEmail())
                .status(user.getStatus())
                .userRoles(roleCodes)
                .createBy(user.getCreateBy())
                .createTime(user.getCreateTime())
                .updateBy(user.getUpdateBy())
                .updateTime(user.getUpdateTime())
                .build();

        log.info("查询用户详情成功");

        return userVO;
    }

    @Override
    public int resetPassword(UserDeleteRequest request) {
        log.info("重置用户密码，参数：{}", request);

        if (request.getIds() == null || request.getIds().isEmpty()) {
            log.warn("重置密码失败：用户ID列表为空");
            return 0;
        }

        // 默认密码：123456
        String defaultPassword = "123456";

        int updatedCount = userDao.resetPassword(request.getIds(), BCryptUtil.encode(defaultPassword));

        log.info("重置密码成功，更新数量：{}", updatedCount);

        return updatedCount;
    }

    @Override
    public List<UserSimpleVO> getAllEnabledUsers() {
        log.info("查询所有启用的用户");

        // 查询所有启用的用户
        List<User> userList = userDao.selectAllEnabledUsers();

        // 转换为VO，包含userAccount字段用于显示
        List<UserSimpleVO> result = userList.stream()
                .map(user -> {
                    UserSimpleVO vo = new UserSimpleVO();
                    vo.setId(user.getId());
                    vo.setUserId(user.getUserId());
                    vo.setUserName(user.getUserName());
                    vo.setUserAccount(user.getUserAccount());
                    return vo;
                })
                .collect(Collectors.toList());

        log.info("查询所有启用的用户成功，数量：{}", result.size());

        return result;
    }
}

