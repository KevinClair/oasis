package com.github.kevin.oasis.models.vo.home;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 最近失败任务（mapper 直出）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class HomeRecentFailedVO {

    private Long fireLogId;

    private Long jobId;

    private String jobName;

    private String status;

    private Long triggerTime;

    private String errorMessage;

    private String executorAddress;
}
