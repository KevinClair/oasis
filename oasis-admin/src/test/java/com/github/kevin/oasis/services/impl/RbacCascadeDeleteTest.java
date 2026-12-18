package com.github.kevin.oasis.services.impl;

import com.github.kevin.oasis.dao.*;
import com.github.kevin.oasis.models.entity.User;
import com.github.kevin.oasis.models.vo.systemManage.MenuDeleteRequest;
import com.github.kevin.oasis.models.vo.systemManage.RoleDeleteRequest;
import com.github.kevin.oasis.models.vo.systemManage.UserDeleteRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

/**
 * 级联删除回归：删除用户/角色/菜单必须同事务清理关联表，防止孤儿数据。
 */
@ExtendWith(MockitoExtension.class)
class RbacCascadeDeleteTest {

    @Mock
    private UserDao userDao;
    @Mock
    private UserRoleDao userRoleDao;
    @Mock
    private RoleDao roleDao;
    @Mock
    private RoleMenuDao roleMenuDao;
    @Mock
    private MenuDao menuDao;

    @Test
    void deleteUsersCascadesUserRoles() {
        UserManageServiceImpl service = new UserManageServiceImpl(userDao, userRoleDao, roleDao);
        User user = mock(User.class);
        when(user.getUserId()).thenReturn("10");
        when(userDao.selectById(1L)).thenReturn(user);
        when(userDao.deleteUsersByIds(anyList())).thenReturn(1);

        UserDeleteRequest request = new UserDeleteRequest();
        request.setIds(List.of(1L));
        service.deleteUsers(request);

        verify(userRoleDao).deleteByUserIds(List.of("10"));
        verify(userDao).deleteUsersByIds(List.of(1L));
    }

    @Test
    void deleteRolesCascadesUserRolesAndRoleMenus() {
        RoleManageServiceImpl service = new RoleManageServiceImpl(roleDao, roleMenuDao, userRoleDao);
        when(roleDao.deleteRolesByIds(anyList())).thenReturn(1);

        RoleDeleteRequest request = new RoleDeleteRequest();
        request.setIds(List.of(5L));
        service.deleteRoles(request);

        verify(userRoleDao).deleteByRoleIds(List.of(5L));
        verify(roleMenuDao).deleteByRoleIds(List.of(5L));
        verify(roleDao).deleteRolesByIds(List.of(5L));
    }

    @Test
    void deleteMenusCascadesRoleMenus() {
        MenuManageServiceImpl service = new MenuManageServiceImpl(menuDao, roleMenuDao);
        when(menuDao.selectByParentId(7L)).thenReturn(List.of());
        when(menuDao.deleteMenusByIds(anyList())).thenReturn(1);

        MenuDeleteRequest request = new MenuDeleteRequest();
        request.setIds(List.of(7L));
        service.deleteMenus(request);

        verify(roleMenuDao).deleteByMenuIds(List.of(7L));
        verify(menuDao).deleteMenusByIds(List.of(7L));
    }
}
