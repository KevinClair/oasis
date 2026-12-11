package com.github.kevin.oasis.controller;

import com.github.kevin.oasis.models.base.Response;
import com.github.kevin.oasis.models.vo.home.GetAnnouncementResponse;
import com.github.kevin.oasis.models.vo.home.HomeOverviewResponse;
import com.github.kevin.oasis.global.oauth.Permission;
import com.github.kevin.oasis.services.HomeService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/home")
@RequiredArgsConstructor
public class HomeController {

    private final HomeService homeService;

    /**
     * 首页调度运行概览
     */
    @GetMapping("/overview")
    @Permission
    public Response<HomeOverviewResponse> getOverview() {
        return Response.success(homeService.getOverview());
    }

    /**
     * 获取公告信息
     *
     * @return
     */
    @GetMapping("/getAnnouncement")
    public Response<GetAnnouncementResponse> getAnnouncement(){
        return Response.success(GetAnnouncementResponse.builder().content("测试公告").title("公告").createTime("2025-10-10 00:00:00").build());
    }
}
