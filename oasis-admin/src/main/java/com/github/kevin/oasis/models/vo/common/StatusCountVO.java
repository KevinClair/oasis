package com.github.kevin.oasis.models.vo.common;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 按状态分组的计数结果，供首页概览等聚合查询复用。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class StatusCountVO {

    private String status;

    private Long count;
}
