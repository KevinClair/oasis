package com.github.kevin.oasis.services.impl;

import com.github.kevin.oasis.dao.RoleDao;
import com.github.kevin.oasis.dao.UserDao;
import com.github.kevin.oasis.dao.UserRoleDao;
import com.github.kevin.oasis.global.oauth.UserThreadLocal;
import com.github.kevin.oasis.models.base.UserInfo;
import com.github.kevin.oasis.models.entity.User;
import com.github.kevin.oasis.models.vo.systemManage.UserSaveRequest;
import com.github.kevin.oasis.utils.BCryptUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserManageServiceImplPasswordTest {

    @Mock
    private UserDao userDao;
    @Mock
    private UserRoleDao userRoleDao;
    @Mock
    private RoleDao roleDao;

    private UserManageServiceImpl service;

    @BeforeEach
    void setUp() {
        UserThreadLocal.setUserInfo(UserInfo.builder().userId("operator-1").userName("Operator").build());
        service = new UserManageServiceImpl(userDao, userRoleDao, roleDao);
    }

    @AfterEach
    void tearDown() {
        UserThreadLocal.clear();
    }

    @Test
    void createUserHashesPasswordAndMarksEncrypted() {
        UserSaveRequest request = saveRequest(null, "plain123");

        service.saveUser(request);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userDao).insert(captor.capture());
        User saved = captor.getValue();
        assertNotEquals("plain123", saved.getPassword());
        assertTrue(BCryptUtil.matches("plain123", saved.getPassword()));
        assertTrue(saved.getIsEncrypted());
        assertFalse(request.toString().contains("plain123"));
    }

    @Test
    void updateUserHashesNewPasswordAndMarksEncrypted() {
        String oldHash = BCryptUtil.encode("old123");
        User existing = User.builder()
                .id(1L)
                .userId("1001")
                .password(oldHash)
                .isEncrypted(true)
                .build();
        when(userDao.selectById(1L)).thenReturn(existing);

        service.saveUser(saveRequest(1L, "new123"));

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userDao).update(captor.capture());
        User updated = captor.getValue();
        assertNotEquals("new123", updated.getPassword());
        assertNotEquals(oldHash, updated.getPassword());
        assertTrue(BCryptUtil.matches("new123", updated.getPassword()));
        assertFalse(BCryptUtil.matches("old123", updated.getPassword()));
        assertTrue(updated.getIsEncrypted());
    }

    @Test
    void updateUserWithoutPasswordPreservesExistingHash() {
        String oldHash = BCryptUtil.encode("old123");
        User existing = User.builder()
                .id(1L)
                .userId("1001")
                .password(oldHash)
                .isEncrypted(true)
                .build();
        when(userDao.selectById(1L)).thenReturn(existing);

        service.saveUser(saveRequest(1L, null));

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userDao).update(captor.capture());
        assertEquals(oldHash, captor.getValue().getPassword());
        assertTrue(captor.getValue().getIsEncrypted());
    }

    private UserSaveRequest saveRequest(Long id, String password) {
        UserSaveRequest request = new UserSaveRequest();
        request.setId(id);
        request.setUserId("1001");
        request.setUserAccount("alice");
        request.setUserName("Alice");
        request.setPassword(password);
        return request;
    }
}
