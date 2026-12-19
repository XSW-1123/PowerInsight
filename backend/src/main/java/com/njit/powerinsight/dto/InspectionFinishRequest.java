package com.njit.powerinsight.dto;

import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * 巡检完成请求：现场照片、巡检备注，以及「发现缺陷」时的人工作业登记。
 *
 * <p>此前使用 {@code Map} 直接强转 {@code List<String>}，类型不符时会抛
 * {@link ClassCastException}；改为强类型 DTO 后由框架统一校验。
 *
 * <p>真实业务中，巡视发现异常需当场定性并登记缺陷（缺陷管理的起点），
 * 因此完成巡检时可直接携带缺陷信息，由后端在同一事务内建档并关联本次任务。
 */
@Data
public class InspectionFinishRequest implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 逐项巡检结果：覆盖任务清单， abnormal 项必须关联缺陷。 */
    private List<CheckResult> checkResults;

    /** 现场照片 URL 列表 */
    private List<String> photos;

    /** 巡检备注 */
    private String remark;

    /** 缺陷类型（READING_ANOMALY/RUST/OIL_LEAK/SWITCH_MISPLACE；为空表示未发现缺陷） */
    private String defectType;

    /** 缺陷等级（GENERAL/SERIOUS/CRITICAL） */
    private String defectLevel;

    /** 缺陷描述（客观、可复核） */
    private String defectDescription;

    /** 处置建议 */
    private String defectSuggestion;

    /** 缺陷取证照片（可选，缺省取第一张现场照片） */
    private String defectImageUrl;

    /** 单个巡检项的实测记录。 */
    @Data
    public static class CheckResult implements Serializable {
        private static final long serialVersionUID = 1L;
        /** 必须与任务 checklist 中的项目一致 */
        private String item;
        /** NORMAL / ABNORMAL */
        private String status;
        /** 温度、电流、电压等数值型项目的实测值 */
        private String value;
        private String unit;
    }
}