package com.github.kevin.oasis.services.impl;

import com.github.kevin.oasis.common.BusinessException;
import com.github.kevin.oasis.dao.ApplicationDao;
import com.github.kevin.oasis.dao.ExecutorNodeDao;
import com.github.kevin.oasis.dao.JobFireLogDao;
import com.github.kevin.oasis.dao.JobLogChunkDao;
import com.github.kevin.oasis.models.entity.Application;
import com.github.kevin.oasis.models.entity.JobFireLog;
import com.github.kevin.oasis.models.entity.JobLogChunk;
import com.github.kevin.oasis.models.vo.executor.ExecutorCallbackResultRequest;
import com.github.kevin.oasis.models.vo.executor.ExecutorLogStreamRequest;
import com.github.kevin.oasis.models.vo.executor.ExecutorRegisterRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

/**
 * 执行器网关回调状态机单元测试。
 */
@ExtendWith(MockitoExtension.class)
class ExecutorGatewayServiceImplTest {

    @Mock
    private ApplicationDao applicationDao;
    @Mock
    private ExecutorNodeDao executorNodeDao;
    @Mock
    private JobFireLogDao jobFireLogDao;
    @Mock
    private JobLogChunkDao jobLogChunkDao;

    private ExecutorGatewayServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new ExecutorGatewayServiceImpl(applicationDao, executorNodeDao, jobFireLogDao, jobLogChunkDao);
    }

    private ExecutorCallbackResultRequest request(String status, Integer attemptNo) {
        ExecutorCallbackResultRequest req = new ExecutorCallbackResultRequest();
        req.setFireLogId(100L);
        req.setStatus(status);
        req.setAttemptNo(attemptNo);
        req.setExecutorAddress("1.2.3.4:19091");
        return req;
    }

    private void stubOwnership(String appCode) {
        when(jobFireLogDao.selectAppCodeByFireLogId(100L)).thenReturn(appCode);
    }

    private void stubCurrent(String status, int attemptNo) {
        when(jobFireLogDao.selectById(100L))
                .thenReturn(JobFireLog.builder().id(100L).status(status).attemptNo(attemptNo).build());
    }

    @Test
    void validSuccessCallbackUpdatesLog() {
        stubOwnership("app");
        stubCurrent("RUNNING", 1);
        when(jobFireLogDao.updateResult(any())).thenReturn(1);

        assertTrue(service.callbackResult("app", request("SUCCESS", 1)));
        verify(jobFireLogDao).updateResult(any());
    }

    @Test
    void illegalStatusRejected() {
        stubOwnership("app");
        stubCurrent("RUNNING", 1);

        assertThrows(BusinessException.class, () -> service.callbackResult("app", request("RUNNING", 1)));
        assertThrows(BusinessException.class, () -> service.callbackResult("app", request("HACKED", 1)));
        verify(jobFireLogDao, never()).updateResult(any());
    }

    @Test
    void staleAttemptIgnoredIdempotently() {
        stubOwnership("app");
        stubCurrent("RUNNING", 3);

        assertTrue(service.callbackResult("app", request("FAILED", 1)));
        verify(jobFireLogDao, never()).updateResult(any());
    }

    @Test
    void duplicateTerminalCallbackIsIdempotent() {
        stubOwnership("app");
        stubCurrent("FAILED", 1);

        assertTrue(service.callbackResult("app", request("FAILED", 1)));
        verify(jobFireLogDao, never()).updateResult(any());
    }

    @Test
    void successIsFinalEvenForHigherAttemptCallback() {
        stubOwnership("app");
        stubCurrent("SUCCESS", 1);

        assertTrue(service.callbackResult("app", request("FAILED", 2)));
        verify(jobFireLogDao, never()).updateResult(any());
    }

    @Test
    void cancelledLogCannotBeResurrected() {
        stubOwnership("app");
        stubCurrent("CANCELLED", 1);

        assertTrue(service.callbackResult("app", request("SUCCESS", 1)));
        verify(jobFireLogDao, never()).updateResult(any());
    }

    @Test
    void guardedZeroRowsTreatedAsIdempotentSuccess() {
        stubOwnership("app");
        stubCurrent("RUNNING", 1);
        // 并发回调已把日志推进到终态：SQL 守卫返回 0 行，不应让执行器无限重试回调。
        when(jobFireLogDao.updateResult(any())).thenReturn(0);

        assertTrue(service.callbackResult("app", request("SUCCESS", 1)));
    }

    @Test
    void ownershipMismatchRejected() {
        stubOwnership("other-app");

        assertThrows(BusinessException.class, () -> service.callbackResult("app", request("SUCCESS", 1)));
        verify(jobFireLogDao, never()).updateResult(any());
    }

    @Test
    void authDisabledSkipsOwnershipCheck() {
        stubCurrent("RUNNING", 1);
        when(jobFireLogDao.updateResult(any())).thenReturn(1);

        assertTrue(service.callbackResult(null, request("SUCCESS", 1)));
        verify(jobFireLogDao, never()).selectAppCodeByFireLogId(any());
    }

    @Test
    void missingFireLogRejected() {
        stubOwnership("app");
        when(jobFireLogDao.selectById(100L)).thenReturn(null);

        assertThrows(BusinessException.class, () -> service.callbackResult("app", request("SUCCESS", 1)));
    }

    @Test
    void registerRejectsWrongAppKey() {
        when(applicationDao.selectByAppCode("app"))
                .thenReturn(Application.builder().appCode("app").appKey("secret").status(true).build());

        ExecutorRegisterRequest req = new ExecutorRegisterRequest();
        req.setAppCode("app");
        req.setAppKey("wrong");
        req.setAddress("1.2.3.4:19091");

        assertThrows(BusinessException.class, () -> service.register(req));
        verify(executorNodeDao, never()).insert(any());
    }

    @Test
    void concurrentRegisterDuplicateKeyFallsBackToUpdate() {
        when(applicationDao.selectByAppCode("app"))
                .thenReturn(Application.builder().appCode("app").appKey("secret").status(true).build());
        com.github.kevin.oasis.models.entity.ExecutorNode existing =
                com.github.kevin.oasis.models.entity.ExecutorNode.builder().id(7L).appCode("app").address("1.2.3.4:19091").build();
        when(executorNodeDao.selectByAppCodeAndAddress("app", "1.2.3.4:19091")).thenReturn(null, existing);
        when(executorNodeDao.insert(any())).thenThrow(new org.springframework.dao.DuplicateKeyException("uk_app_addr"));

        ExecutorRegisterRequest req = new ExecutorRegisterRequest();
        req.setAppCode("app");
        req.setAppKey("secret");
        req.setAddress("1.2.3.4:19091");

        assertTrue(service.register(req));
        verify(executorNodeDao).updateHeartbeat(any());
    }

    @Test
    void registerAcceptsCorrectAppKey() {
        when(applicationDao.selectByAppCode("app"))
                .thenReturn(Application.builder().appCode("app").appKey("secret").status(true).build());
        when(executorNodeDao.selectByAppCodeAndAddress("app", "1.2.3.4:19091")).thenReturn(null);

        ExecutorRegisterRequest req = new ExecutorRegisterRequest();
        req.setAppCode("app");
        req.setAppKey("secret");
        req.setAddress("1.2.3.4:19091");

        assertTrue(service.register(req));
        verify(executorNodeDao).insert(any());
    }

    @Test
    void logStreamUpsertsChunksWithSeqRange() {
        stubOwnership("app");
        when(jobLogChunkDao.upsertBatch(anyList())).thenReturn(2);

        assertTrue(service.logStream("app", streamRequest(1, 2)));

        ArgumentCaptor<java.util.List<JobLogChunk>> captor = ArgumentCaptor.forClass(java.util.List.class);
        verify(jobLogChunkDao).upsertBatch(captor.capture());
        assertEquals(2, captor.getValue().size());
        assertEquals(1, captor.getValue().get(0).getSeqNo());
        assertEquals(2, captor.getValue().get(1).getSeqNo());
    }

    @Test
    void logStreamRejectsSeqRangeMismatch() {
        stubOwnership("app");
        ExecutorLogStreamRequest request = streamRequest(1, 2);
        request.setSeqNoEnd(3);

        assertThrows(BusinessException.class, () -> service.logStream("app", request));
        verify(jobLogChunkDao, never()).upsertBatch(anyList());
    }

    private ExecutorLogStreamRequest streamRequest(int start, int end) {
        ExecutorLogStreamRequest request = new ExecutorLogStreamRequest();
        request.setFireLogId(100L);
        request.setSeqNoStart(start);
        request.setSeqNoEnd(end);
        java.util.List<ExecutorLogStreamRequest.LogLine> lines = new java.util.ArrayList<>();
        for (int seq = start; seq <= end; seq++) {
            ExecutorLogStreamRequest.LogLine line = new ExecutorLogStreamRequest.LogLine();
            line.setSeqNo(seq);
            line.setLogTime(1000L + seq);
            line.setLogContent("line-" + seq);
            lines.add(line);
        }
        request.setLogs(lines);
        return request;
    }
}
