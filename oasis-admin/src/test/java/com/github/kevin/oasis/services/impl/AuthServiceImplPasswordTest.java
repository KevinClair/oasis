package com.github.kevin.oasis.services.impl;

import com.github.kevin.oasis.common.BusinessException;
import com.github.kevin.oasis.common.ResponseStatusEnums;
import com.github.kevin.oasis.dao.UserDao;
import com.github.kevin.oasis.models.entity.User;
import com.github.kevin.oasis.models.vo.oauth.ChangePasswordRequest;
import com.github.kevin.oasis.models.vo.oauth.LoginRequest;
import com.github.kevin.oasis.models.vo.oauth.LoginResponse;
import com.github.kevin.oasis.utils.BCryptUtil;
import com.github.kevin.oasis.utils.JwtTokenUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceImplPasswordTest {

    @Mock
    private UserDao userDao;
    @Mock
    private JwtTokenUtils jwtTokenUtils;

    private AuthServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new AuthServiceImpl(userDao, jwtTokenUtils);
    }

    @Test
    void loginVerifiesBcryptHash() {
        User user = user(true, BCryptUtil.encode("secret123"));
        when(userDao.selectByUserAccountOrUserId("alice")).thenReturn(user);
        when(jwtTokenUtils.generateToken("1001", "Alice", false)).thenReturn("token");

        LoginResponse response = service.login(loginRequest("secret123"));

        assertEquals("token", response.getToken());
        verify(userDao, never()).upgradePassword(any(), any());
    }

    @Test
    void loginRejectsWrongBcryptPassword() {
        User user = user(true, BCryptUtil.encode("secret123"));
        when(userDao.selectByUserAccountOrUserId("alice")).thenReturn(user);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.login(loginRequest("wrong123")));

        assertEquals(ResponseStatusEnums.NEED_LOGIN.getCode(), exception.getCode());
        verify(jwtTokenUtils, never()).generateToken(any(), any(), any());
        verify(userDao, never()).upgradePassword(any(), any());
    }

    @Test
    void loginMigratesLegacyPlaintextPassword() {
        User user = user(false, "legacy123");
        when(userDao.selectByUserAccountOrUserId("alice")).thenReturn(user);
        when(userDao.upgradePassword(eq(1L), anyString())).thenReturn(1);
        when(jwtTokenUtils.generateToken("1001", "Alice", false)).thenReturn("token");

        LoginResponse response = service.login(loginRequest("legacy123"));

        assertEquals("token", response.getToken());
        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(userDao).upgradePassword(eq(1L), captor.capture());
        assertNotEquals("legacy123", captor.getValue());
        assertTrue(BCryptUtil.matches("legacy123", captor.getValue()));
    }

    @Test
    void loginRejectsWrongLegacyPasswordWithoutMigration() {
        User user = user(false, "legacy123");
        when(userDao.selectByUserAccountOrUserId("alice")).thenReturn(user);

        assertThrows(BusinessException.class, () -> service.login(loginRequest("wrong123")));

        verify(userDao, never()).upgradePassword(any(), any());
        verify(jwtTokenUtils, never()).generateToken(any(), any(), any());
    }

    @Test
    void loginDoesNotIssueTokenWhenLegacyMigrationFails() {
        User user = user(false, "legacy123");
        when(userDao.selectByUserAccountOrUserId("alice")).thenReturn(user);
        when(userDao.upgradePassword(eq(1L), anyString())).thenReturn(0);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.login(loginRequest("legacy123")));

        assertEquals(ResponseStatusEnums.FAIL.getCode(), exception.getCode());
        verify(jwtTokenUtils, never()).generateToken(any(), any(), any());
    }

    @Test
    void loginRejectsDisabledUser() {
        User user = user(true, BCryptUtil.encode("secret123"));
        user.setStatus(false);
        when(userDao.selectByUserAccountOrUserId("alice")).thenReturn(user);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.login(loginRequest("secret123")));

        assertEquals(ResponseStatusEnums.FAIL.getCode(), exception.getCode());
        verify(jwtTokenUtils, never()).generateToken(any(), any(), any());
    }

    @Test
    void changePasswordAcceptsLegacyPlaintextAndStoresBcryptHash() {
        User user = user(false, "old123");
        when(userDao.selectByUserAccountOrUserId("alice")).thenReturn(user);
        when(userDao.updatePassword(eq("alice"), anyString())).thenReturn(1);

        assertTrue(service.changePassword(changePasswordRequest("old123", "new123")));

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(userDao).updatePassword(eq("alice"), captor.capture());
        assertNotEquals("new123", captor.getValue());
        assertTrue(BCryptUtil.matches("new123", captor.getValue()));
    }

    @Test
    void changePasswordRejectsWrongBcryptOldPassword() {
        User user = user(true, BCryptUtil.encode("old123"));
        when(userDao.selectByUserAccountOrUserId("alice")).thenReturn(user);

        assertThrows(BusinessException.class,
                () -> service.changePassword(changePasswordRequest("wrong123", "new123")));

        verify(userDao, never()).updatePassword(any(), any());
    }

    private User user(boolean encrypted, String password) {
        return User.builder()
                .id(1L)
                .userId("1001")
                .userAccount("alice")
                .userName("Alice")
                .password(password)
                .isEncrypted(encrypted)
                .status(true)
                .build();
    }

    private LoginRequest loginRequest(String password) {
        LoginRequest request = new LoginRequest();
        request.setUser("alice");
        request.setPassword(password);
        request.setRememberMe(false);
        return request;
    }

    private ChangePasswordRequest changePasswordRequest(String oldPassword, String newPassword) {
        ChangePasswordRequest request = new ChangePasswordRequest();
        request.setUserAccount("alice");
        request.setOldPassword(oldPassword);
        request.setNewPassword(newPassword);
        return request;
    }
}
