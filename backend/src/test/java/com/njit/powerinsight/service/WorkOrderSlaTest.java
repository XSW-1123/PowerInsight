package com.njit.powerinsight.service;

import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.entity.WorkOrder;
import com.njit.powerinsight.mapper.DefectMapper;
import com.njit.powerinsight.mapper.TicketMapper;
import com.njit.powerinsight.mapper.WorkOrderMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WorkOrderSlaTest {

    private WorkOrderMapper orderMapper;
    private WorkOrderService service;

    @BeforeEach
    void setUp() {
        orderMapper = mock(WorkOrderMapper.class);
        service = new WorkOrderService(mock(DefectMapper.class), mock(TicketMapper.class));
        ReflectionTestUtils.setField(service, "baseMapper", orderMapper);
    }

    @Test
    void urgent_order_past_four_hours_is_overdue() {
        WorkOrder order = new WorkOrder();
        order.setPriority("URGENT");
        order.setStatus("ASSIGNED");
        order.setCreateTime(LocalDateTime.now().minusHours(5));
        WorkOrderService.applySla(order);
        assertThat(order.getSlaDueTime()).isNotNull();
        assertThat(order.getSlaOverdue()).isTrue();
        assertThat(order.getSlaRemainingHours()).isNegative();
    }

    @Test
    void closed_order_reports_missed_target_instead_of_current_overdue() {
        WorkOrder order = new WorkOrder();
        order.setPriority("HIGH");
        order.setStatus("CLOSED");
        order.setCreateTime(LocalDateTime.now().minusDays(2));
        order.setAcceptTime(LocalDateTime.now().minusDays(1));
        WorkOrderService.applySla(order);
        assertThat(order.getSlaOverdue()).isFalse();
        assertThat(order.getSlaMissed()).isTrue();
    }

    @Test
    void finish_requires_cause_analysis_not_only_result() {
        WorkOrder order = new WorkOrder();
        order.setId(9L);
        order.setStatus("HANDLING");
        order.setAssignee("李维修");
        when(orderMapper.selectById(9L)).thenReturn(order);

        assertThatThrownBy(() -> service.finish(9L, "已复紧端子并复测合格", "  ", null, "李维修"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("原因分析");
        verify(orderMapper, never()).updateById(any());
    }

    @Test
    void finish_records_result_cause_and_spare_parts() {
        WorkOrder order = new WorkOrder();
        order.setId(9L);
        order.setStatus("HANDLING");
        order.setAssignee("李维修");
        when(orderMapper.selectById(9L)).thenReturn(order);

        service.finish(9L, "更换氧化端子并复紧，回路电阻 42μΩ，合格",
                "柜内湿度偏高导致端子氧化", "接线端子 3 只", "李维修");

        assertThat(order.getStatus()).isEqualTo("ACCEPTING");
        assertThat(order.getCauseAnalysis()).contains("端子氧化");
        assertThat(order.getSpareParts()).contains("接线端子");
        verify(orderMapper).updateById(order);
    }
}