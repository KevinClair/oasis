package com.github.kevin.oasis.global.exception;

import com.github.kevin.oasis.common.BusinessException;
import com.github.kevin.oasis.models.base.Response;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 404 语义回归：路径不得被兜底处理器误报为 1004 系统异常。
 */
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void missingResourceReturnsNotFoundCode() {
        Response<Void> response = handler.handleNoResourceFound(new NoResourceFoundException(HttpMethod.GET, "no/such/path"));
        assertEquals("1005", response.getCode());
        assertTrue(response.getMsg().contains("no/such/path"));
    }

    @Test
    void businessExceptionKeepsItsCode() {
        Response<Void> response = handler.handleBusinessException(new BusinessException("1000", "biz"));
        assertEquals("1000", response.getCode());
        assertEquals("biz", response.getMsg());
    }
}
