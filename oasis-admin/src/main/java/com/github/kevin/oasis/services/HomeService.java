package com.github.kevin.oasis.services;

import com.github.kevin.oasis.models.vo.home.HomeOverviewResponse;

public interface HomeService {

    /**
     * 首页调度运行概览。
     */
    HomeOverviewResponse getOverview();
}
