package com.github.kevin.oasis.dao;

import com.github.kevin.oasis.models.entity.ExecutorNode;
import com.github.kevin.oasis.models.vo.common.StatusCountVO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface ExecutorNodeDao {

    ExecutorNode selectByAppCodeAndAddress(@Param("appCode") String appCode, @Param("address") String address);

    List<ExecutorNode> selectOnlineByAppCode(@Param("appCode") String appCode, @Param("heartbeatAfter") Long heartbeatAfter);

    int insert(ExecutorNode node);

    int updateHeartbeat(ExecutorNode node);

    int markOfflineByHeartbeatBefore(@Param("heartbeatBefore") Long heartbeatBefore);

    /** 删除长时间处于 OFFLINE 状态的节点记录，分批执行 */
    int deleteOfflineBefore(@Param("heartbeatBefore") Long heartbeatBefore, @Param("limit") Integer limit);

    /** 按状态统计执行器节点数 */
    List<StatusCountVO> countGroupByStatus();
}
