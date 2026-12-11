package com.github.kevin.oasis.services;

import com.github.kevin.oasis.models.entity.JobInfo;

public interface JobTriggerExecutorService {

    /**
     * 同步触发任务。调用方线程内完成“落库 -> 分发 -> 状态更新”，
     * 供手动触发等需要等待结果的场景使用。
     */
    Long trigger(JobInfo jobInfo, String triggerType, String triggerParam, Integer attemptNo);

    /**
     * 异步触发任务。调度扫描/时间轮统一走该入口，
     * 触发与 HTTP 下发在专用线程池中执行，不阻塞调度线程。
     */
    void triggerAsync(JobInfo jobInfo, String triggerType, String triggerParam, Integer attemptNo);
}
