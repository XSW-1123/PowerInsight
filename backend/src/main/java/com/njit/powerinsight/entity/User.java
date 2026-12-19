package com.njit.powerinsight.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 系统用户（演示轻量鉴权：BCrypt 校验 + 内存令牌）。
 */
@Data
@TableName("pi_user")
public class User implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;

    private String username;

    /** BCrypt 密文；禁止通过用户列表或资料接口序列化返回。 */
    @com.fasterxml.jackson.annotation.JsonIgnore
    private String password;

    private String realName;

    /** ADMIN/INSPECTOR/REPAIRER */
    private String role;

    /** 账号状态：PENDING 待审批 / ACTIVE 正常 / REJECTED 已驳回 / DISABLED 已停用 */
    private String status;

    /** 所属电网单位/集体（实名注册时填写，管理员审批时核定） */
    private String orgName;

    /** 部门/班组 */
    private String department;

    /** 工号/员工编号，用于管理员实名核验；不采集身份证等敏感证件号 */
    private String employeeNo;

    private String phone;

    private String email;

    /** 注册时申请岗位；审批时管理员可调整为实际上岗角色 */
    private String requestedRole;

    /** 驳回或停用原因，向本人展示 */
    private String statusReason;

    /** 审批管理员 ID 与审批时间，形成可追溯的账号生命周期 */
    private Long approvedBy;

    private LocalDateTime approvedAt;

    private LocalDateTime lastLoginAt;

    private String lastLoginIp;

    /** TOTP 密钥：生产应通过 KMS/密钥管理加密后再落库 */
    @com.fasterxml.jackson.annotation.JsonIgnore
    private String mfaSecret;

    private Boolean mfaEnabled;

    /** 已成功使用的 TOTP 时间步，防同一动态码重放 */
    @com.fasterxml.jackson.annotation.JsonIgnore
    private Long lastTotpStep;

    private LocalDateTime passwordChangedAt;

    /** 管理员重置密码后置为 true；本人成功改密后清除。 */
    private Boolean mustChangePassword;

    private LocalDateTime createTime;
}
