package com.njit.powerinsight.service;

import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.dto.InspectionFinishRequest;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 真实业务红线：角色制衡、作业窗口与逐项实测。 */
class SafetyBusinessRuleTest {

    @Test
    void ticket_roles_must_not_conflict() {
        assertThatThrownBy(() -> TicketService.validateRoleSeparation(
                "OPERATION", null, null, "李维修", "李维修"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("监护人");
        assertThatThrownBy(() -> TicketService.validateRoleSeparation(
                "WORK", "系统管理员", "系统管理员", "李维修", "张巡检"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("三者");
        assertThatCode(() -> TicketService.validateRoleSeparation(
                "WORK", "系统管理员", "张巡检", "李维修", "王监护"))
                .doesNotThrowAnyException();
    }

    @Test
    void ticket_schedule_must_be_complete_and_ordered() {
        LocalDateTime now = LocalDateTime.now();
        assertThatThrownBy(() -> TicketService.validateSchedule(null, now.plusHours(1)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> TicketService.validateSchedule(now, now))
                .isInstanceOf(BusinessException.class);
        assertThatCode(() -> TicketService.validateSchedule(now, now.plusHours(2)))
                .doesNotThrowAnyException();
    }

    @Test
    void inspection_requires_complete_results_and_measurements() {
        String checklist = "[\"外观检查\",\"温升/红外测温\"]";
        assertThatThrownBy(() -> InspectionTaskService.validateCheckResults(checklist, List.of()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("逐项");

        InspectionFinishRequest.CheckResult visual = result("外观检查", "NORMAL", null, null);
        InspectionFinishRequest.CheckResult noValue = result("温升/红外测温", "NORMAL", null, null);
        assertThatThrownBy(() -> InspectionTaskService.validateCheckResults(checklist, List.of(visual, noValue)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("实测值");

        InspectionFinishRequest.CheckResult temperature = result("温升/红外测温", "NORMAL", "46.8", "℃");
        assertThatCode(() -> InspectionTaskService.validateCheckResults(checklist, List.of(visual, temperature)))
                .doesNotThrowAnyException();
    }

    private static InspectionFinishRequest.CheckResult result(String item, String status, String value, String unit) {
        InspectionFinishRequest.CheckResult result = new InspectionFinishRequest.CheckResult();
        result.setItem(item);
        result.setStatus(status);
        result.setValue(value);
        result.setUnit(unit);
        return result;
    }
}
