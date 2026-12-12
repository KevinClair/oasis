package com.github.kevin.oasis.dao;

import com.github.kevin.oasis.models.entity.JobFireLog;
import com.github.kevin.oasis.models.vo.common.StatusCountVO;
import com.github.kevin.oasis.models.vo.home.HomeRecentFailedVO;
import com.github.kevin.oasis.models.vo.home.HomeTrendPointVO;
import com.github.kevin.oasis.models.vo.schedule.JobLogListRequest;
import com.github.kevin.oasis.models.vo.schedule.JobLogVO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface JobFireLogDao {

    int insert(JobFireLog log);

    List<JobLogVO> selectLogList(@Param("request") JobLogListRequest request);

    Long countLogList(@Param("request") JobLogListRequest request);

    JobLogVO selectLogDetailById(@Param("id") Long id);

    JobFireLog selectById(@Param("id") Long id);

    int updateResult(@Param("log") JobFireLog log);

    int updateDispatch(@Param("log") JobFireLog log);

    String selectAppCodeByFireLogId(@Param("fireLogId") Long fireLogId);

    List<JobFireLog> selectRunningByJobId(@Param("jobId") Long jobId);

    int cancelRunningByJobId(@Param("jobId") Long jobId);

    /** 查询指定时间之后状态为 FAILED 或 TIMEOUT 的执行日志 */
    List<JobFireLog> selectFailedSince(@Param("since") Long since, @Param("limit") int limit);

    /** 将超过执行期限仍处于 RUNNING 的日志标记为 TIMEOUT，兜底回调丢失场景 */
    int markTimeoutRunning(@Param("nowMs") Long nowMs, @Param("graceMs") Long graceMs);

    /** 将长时间 PENDING 且无补偿队列记录的日志标记为 FAILED */
    int markStalePending(@Param("deadlineMs") Long deadlineMs);

    /** 删除指定时间之前的终端状态执行日志，分批执行 */
    int deleteTerminalBefore(@Param("cutoffMillis") Long cutoffMillis, @Param("limit") Integer limit);

    /** 按状态统计指定时间之后的执行日志数 */
    List<StatusCountVO> countGroupByStatusSince(@Param("since") Long since);

    /** 按状态统计执行日志总数 */
    Long countByStatus(@Param("status") String status);

    /** 近 24 小时触发次数按小时聚合 */
    List<HomeTrendPointVO> selectHourlyTriggerCount(@Param("since") Long since);

    /** 最近失败的执行日志（含任务名） */
    List<HomeRecentFailedVO> selectRecentFailed(@Param("limit") Integer limit);
}
