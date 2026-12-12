package com.github.kevin.oasis.dao;

import com.github.kevin.oasis.models.entity.JobSchedule;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface JobScheduleDao {

    JobSchedule selectByJobId(@Param("jobId") Long jobId);

    List<JobSchedule> selectByJobIds(@Param("jobIds") List<Long> jobIds);

    int insert(JobSchedule schedule);

    int updateByJobId(JobSchedule schedule);

    int updateTriggerStatusByJobIds(@Param("jobIds") List<Long> jobIds, @Param("status") Boolean status);

    List<JobSchedule> selectDueSchedules(@Param("nowTime") Long nowTime, @Param("limit") Integer limit);

    List<JobSchedule> selectDueSchedulesByShards(@Param("nowTime") Long nowTime,
                                                 @Param("limit") Integer limit,
                                                 @Param("shardIds") List<Integer> shardIds);

    /**
     * 查询 next_trigger_time 在 endTime 之前（含逾期未触发）的调度，
     * 按触发时间升序，供时间轮预加载使用。
     */
    List<JobSchedule> selectSchedulesDueBefore(@Param("endTime") Long endTime,
                                               @Param("limit") Integer limit);

    List<JobSchedule> selectSchedulesDueBeforeByShards(@Param("endTime") Long endTime,
                                                       @Param("limit") Integer limit,
                                                       @Param("shardIds") List<Integer> shardIds);

    int claimAndUpdateNextTrigger(@Param("jobId") Long jobId,
                                  @Param("expectedVersion") Long expectedVersion,
                                  @Param("expectedNextTriggerTime") Long expectedNextTriggerTime,
                                  @Param("nextTriggerTime") Long nextTriggerTime,
                                  @Param("triggerStatus") Boolean triggerStatus);
}
