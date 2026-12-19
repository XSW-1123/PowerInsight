package com.njit.powerinsight.dto;

import lombok.Data;

/** 管理员审批/停用/角色调整的统一请求体。 */
@Data
public class UserReviewRequest {
    private String role;
    private String orgName;
    private String department;
    private String reason;
}