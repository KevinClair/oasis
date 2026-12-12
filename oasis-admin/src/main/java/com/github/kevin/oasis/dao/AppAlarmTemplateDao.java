package com.github.kevin.oasis.dao;

import com.github.kevin.oasis.models.entity.AppAlarmTemplate;

import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AppAlarmTemplateDao {

    AppAlarmTemplate selectByAppCode(@Param("appCode") String appCode);

    List<AppAlarmTemplate> selectByAppCodes(@Param("appCodes") List<String> appCodes);

    int insert(AppAlarmTemplate template);

    int updateByAppCode(AppAlarmTemplate template);
}
