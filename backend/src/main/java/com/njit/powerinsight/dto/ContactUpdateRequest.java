package com.njit.powerinsight.dto;

import lombok.Data;

/** 个人中心可自助维护的联系方式；姓名、单位、岗位、工号属于实名要素，只能由管理员核定。 */
@Data
public class ContactUpdateRequest {
    private String phone;
    private String email;
}