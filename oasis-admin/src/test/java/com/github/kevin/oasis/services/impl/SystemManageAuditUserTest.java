package com.github.kevin.oasis.services.impl;

import com.github.kevin.oasis.common.BusinessException;
import com.github.kevin.oasis.common.ResponseStatusEnums;
import com.github.kevin.oasis.dao.*;
import com.github.kevin.oasis.global.oauth.UserThreadLocal;
import com.github.kevin.oasis.models.base.UserInfo;
import com.github.kevin.oasis.models.entity.*;
import com.github.kevin.oasis.models.vo.systemManage.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SystemManageAuditUserTest {

    private static final String OPERATOR = "operator-100";
    private static final String CREATOR = "creator-1";

    @Mock
    private RoleDao roleDao;
    @Mock
    private RoleMenuDao roleMenuDao;
    @Mock
    private UserRoleDao userRoleDao;
    @Mock
    private UserDao userDao;
    @Mock
    private MenuDao menuDao;
    @Mock
    private AnnouncementDao announcementDao;

    @Captor
    private ArgumentCaptor<List<RoleMenu>> roleMenuListCaptor;
    @Captor
    private ArgumentCaptor<List<UserRole>> userRoleListCaptor;

    private RoleManageServiceImpl roleService;
    private UserManageServiceImpl userService;
    private MenuManageServiceImpl menuService;
    private AnnouncementManageServiceImpl announcementService;

    @BeforeEach
    void setUp() {
        UserThreadLocal.setUserInfo(UserInfo.builder().userId(OPERATOR).userName("Operator").build());
        roleService = new RoleManageServiceImpl(roleDao, roleMenuDao, userRoleDao);
        userService = new UserManageServiceImpl(userDao, userRoleDao, roleDao);
        menuService = new MenuManageServiceImpl(menuDao, roleMenuDao);
        announcementService = new AnnouncementManageServiceImpl(announcementDao);
    }

    @AfterEach
    void tearDown() {
        UserThreadLocal.clear();
    }

    @Test
    void createRoleRecordsCurrentUser() {
        RoleSaveRequest request = new RoleSaveRequest();
        request.setRoleName("Role");
        request.setRoleCode("role");

        roleService.saveRole(request);

        ArgumentCaptor<Role> captor = ArgumentCaptor.forClass(Role.class);
        verify(roleDao).insert(captor.capture());
        assertEquals(OPERATOR, captor.getValue().getCreateBy());
        assertEquals(OPERATOR, captor.getValue().getUpdateBy());
    }

    @Test
    void updateRoleRecordsCurrentUserAndPreservesCreateBy() {
        Role existing = Role.builder().id(1L).createBy(CREATOR).build();
        when(roleDao.selectById(1L)).thenReturn(existing);
        RoleSaveRequest request = new RoleSaveRequest();
        request.setId(1L);
        request.setRoleName("Role");
        request.setRoleCode("role");

        roleService.saveRole(request);

        ArgumentCaptor<Role> captor = ArgumentCaptor.forClass(Role.class);
        verify(roleDao).update(captor.capture());
        assertEquals(CREATOR, captor.getValue().getCreateBy());
        assertEquals(OPERATOR, captor.getValue().getUpdateBy());
    }

    @Test
    void saveRoleMenusRecordsCurrentUser() {
        when(roleDao.selectById(1L)).thenReturn(Role.builder().id(1L).build());
        RoleMenuSaveRequest request = new RoleMenuSaveRequest();
        request.setRoleId(1L);
        request.setMenuIds(List.of(10L, 11L));

        roleService.saveRoleMenus(request);

        verify(roleMenuDao).batchInsert(roleMenuListCaptor.capture());
        List<RoleMenu> saved = roleMenuListCaptor.getValue();
        assertEquals(2, saved.size());
        assertTrue(saved.stream().allMatch(item -> OPERATOR.equals(item.getCreateBy())));
    }

    @Test
    void createUserRecordsCurrentUser() {
        UserSaveRequest request = new UserSaveRequest();
        request.setUserName("Alice");
        request.setPassword("plain123");

        userService.saveUser(request);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userDao).insert(captor.capture());
        assertEquals(OPERATOR, captor.getValue().getCreateBy());
        assertEquals(OPERATOR, captor.getValue().getUpdateBy());
    }

    @Test
    void updateUserRecordsCurrentUserAndPreservesCreateBy() {
        User existing = User.builder().id(1L).userId("1001").createBy(CREATOR).build();
        when(userDao.selectById(1L)).thenReturn(existing);
        UserSaveRequest request = new UserSaveRequest();
        request.setId(1L);
        request.setUserName("Alice");

        userService.saveUser(request);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userDao).update(captor.capture());
        assertEquals(CREATOR, captor.getValue().getCreateBy());
        assertEquals(OPERATOR, captor.getValue().getUpdateBy());
    }

    @Test
    void saveUserRolesRecordsCurrentUser() {
        when(roleDao.selectByRoleCode("role")).thenReturn(Role.builder().id(5L).roleCode("role").build());
        UserSaveRequest request = new UserSaveRequest();
        request.setUserId("1001");
        request.setUserName("Alice");
        request.setPassword("plain123");
        request.setUserRoles(List.of("role"));

        userService.saveUser(request);

        verify(userRoleDao).batchInsert(userRoleListCaptor.capture());
        List<UserRole> saved = userRoleListCaptor.getValue();
        assertEquals(1, saved.size());
        assertEquals(OPERATOR, saved.get(0).getCreateBy());
    }

    @Test
    void createMenuRecordsCurrentUser() {
        MenuSaveRequest request = new MenuSaveRequest();
        request.setMenuType(2);
        request.setMenuName("Menu");
        request.setRouteName("menu");
        request.setRoutePath("/menu");

        menuService.saveMenu(request);

        ArgumentCaptor<Menu> captor = ArgumentCaptor.forClass(Menu.class);
        verify(menuDao).insert(captor.capture());
        assertEquals(OPERATOR, captor.getValue().getCreateBy());
        assertEquals(OPERATOR, captor.getValue().getUpdateBy());
    }

    @Test
    void updateMenuRecordsCurrentUserAndPreservesCreateBy() {
        Menu existing = Menu.builder().id(1L).createBy(CREATOR).build();
        when(menuDao.selectById(1L)).thenReturn(existing);
        MenuSaveRequest request = new MenuSaveRequest();
        request.setId(1L);
        request.setMenuType(2);
        request.setMenuName("Menu");
        request.setRouteName("menu");
        request.setRoutePath("/menu");

        menuService.saveMenu(request);

        ArgumentCaptor<Menu> captor = ArgumentCaptor.forClass(Menu.class);
        verify(menuDao).update(captor.capture());
        assertEquals(CREATOR, captor.getValue().getCreateBy());
        assertEquals(OPERATOR, captor.getValue().getUpdateBy());
    }

    @Test
    void createAnnouncementRecordsCurrentUser() {
        AnnouncementSaveRequest request = AnnouncementSaveRequest.builder()
                .title("Title")
                .content("Content")
                .type("notice")
                .build();

        announcementService.saveAnnouncement(request);

        ArgumentCaptor<Announcement> captor = ArgumentCaptor.forClass(Announcement.class);
        verify(announcementDao).insert(captor.capture());
        assertEquals(OPERATOR, captor.getValue().getCreateBy());
        assertEquals(OPERATOR, captor.getValue().getUpdateBy());
    }

    @Test
    void updateAnnouncementRecordsCurrentUserAndPreservesCreateBy() {
        Announcement existing = Announcement.builder().id(1L).createBy(CREATOR).build();
        when(announcementDao.selectById(1L)).thenReturn(existing);
        AnnouncementSaveRequest request = AnnouncementSaveRequest.builder()
                .id(1L)
                .title("Title")
                .content("Content")
                .type("notice")
                .build();

        announcementService.saveAnnouncement(request);

        ArgumentCaptor<Announcement> captor = ArgumentCaptor.forClass(Announcement.class);
        verify(announcementDao).update(captor.capture());
        assertEquals(CREATOR, captor.getValue().getCreateBy());
        assertEquals(OPERATOR, captor.getValue().getUpdateBy());
    }

    @Test
    void saveWithoutCurrentUserFailsClosed() {
        UserThreadLocal.clear();
        AnnouncementSaveRequest request = AnnouncementSaveRequest.builder()
                .title("Title")
                .content("Content")
                .type("notice")
                .build();

        BusinessException exception = assertThrows(BusinessException.class,
                () -> announcementService.saveAnnouncement(request));

        assertEquals(ResponseStatusEnums.NEED_LOGIN.getCode(), exception.getCode());
    }
}
