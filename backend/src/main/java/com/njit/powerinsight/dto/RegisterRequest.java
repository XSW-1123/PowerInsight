package com.njit.powerinsight.dto;

import lombok.Data;

/**
 * 实名注册申请。
 *
 * <p>只采集运维管理必需的身份要素，不采集身份证号、住址等敏感个人信息；
 * 账号默认进入 PENDING，必须由管理员核验单位与工号后审批激活。
 */
@Data
public class RegisterRequest {

    private String username;
    private String password;
    private String confirmPassword;
    private String realName;
    private String phone;
    private String email;
    private String orgName;
    private String department;
    private String employeeNo;
    /** 申请岗位，仅允许 INSPECTOR / REPAIRER，最终由管理员核定 */
    private String requestedRole;
    private String captchaId;
    private String captchaAnswer;
}