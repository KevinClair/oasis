package com.github.kevin.oasis.models.vo.home;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 触发趋势按小时聚合结果（mapper 直出）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class HomeTrendPointVO {

    private Long hourMs;

    private Long count;
}
