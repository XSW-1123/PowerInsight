package com.njit.powerinsight.service;

import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.entity.Defect;
import com.njit.powerinsight.entity.Ticket;
import com.njit.powerinsight.entity.WorkOrder;
import com.njit.powerinsight.mapper.DefectMapper;
import com.njit.powerinsight.mapper.TicketMapper;
import com.njit.powerinsight.mapper.WorkOrderMapper;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 防绕过测试：旧校验存档不能替代当前步骤，未终结票据不能验收。 */
class SafetyClosureTest {

    @Test
    void issue_recalculates_current_steps_instead_of_trusting_stored_pass() {
        TicketMapper mapper = mock(TicketMapper.class);
        TicketService service = new TicketService();
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        Ticket ticket = ticket("DRAFT");
        ticket.setSteps("[\"核对设备名称与编号\",\"带接地直接合上断路器送电\"]");
        ticket.setFiveCheck("[{\"name\":\"伪造存档\",\"pass\":true}]");
        when(mapper.selectById(1L)).thenReturn(ticket);

        assertThatThrownBy(() -> service.issue(1L, "系统管理员"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("复核");
    }

    @Test
    void finish_rejects_unconfirmed_steps() {
        TicketMapper mapper = mock(TicketMapper.class);
        TicketService service = new TicketService();
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        Ticket ticket = ticket("EXECUTING");
        ticket.setStepLogs("[]");
        when(mapper.selectById(1L)).thenReturn(ticket);

        assertThatThrownBy(() -> service.finish(1L, "人员撤离，工具清点完成，接地已拆除"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("禁止提前终结");
    }

    @Test
    void acceptance_closes_defect_only_when_tickets_are_closed() {
        WorkOrderMapper orderMapper = mock(WorkOrderMapper.class);
        DefectMapper defectMapper = mock(DefectMapper.class);
        TicketMapper ticketMapper = mock(TicketMapper.class);
        WorkOrderService service = new WorkOrderService(defectMapper, ticketMapper);
        ReflectionTestUtils.setField(service, "baseMapper", orderMapper);
        WorkOrder order = new WorkOrder();
        order.setId(8L);
        order.setDefectId(3L);
        order.setStatus("ACCEPTING");
        Defect defect = new Defect();
        defect.setId(3L);
        defect.setStatus("HANDLING");
        when(orderMapper.selectById(8L)).thenReturn(order);
        when(ticketMapper.selectCount(any())).thenReturn(0L);
        when(defectMapper.selectById(3L)).thenReturn(defect);

        service.accept(8L, "设备复测正常，无遗留问题");

        assertThat(order.getStatus()).isEqualTo("CLOSED");
        assertThat(defect.getStatus()).isEqualTo("CLOSED");
        verify(defectMapper).updateById(defect);
    }

    @Test
    void acceptance_rejects_active_ticket() {
        WorkOrderMapper orderMapper = mock(WorkOrderMapper.class);
        DefectMapper defectMapper = mock(DefectMapper.class);
        TicketMapper ticketMapper = mock(TicketMapper.class);
        WorkOrderService service = new WorkOrderService(defectMapper, ticketMapper);
        ReflectionTestUtils.setField(service, "baseMapper", orderMapper);
        WorkOrder order = new WorkOrder();
        order.setId(8L);
        order.setStatus("ACCEPTING");
        when(orderMapper.selectById(8L)).thenReturn(order);
        when(ticketMapper.selectCount(any())).thenReturn(1L);

        assertThatThrownBy(() -> service.accept(8L, "验收合格"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("尚未终结");
    }

    private static Ticket ticket(String status) {
        Ticket ticket = new Ticket();
        ticket.setId(1L);
        ticket.setTicketType("OPERATION");
        ticket.setStatus(status);
        ticket.setOperatorName("李维修");
        ticket.setGuardian("张巡检");
        ticket.setSteps("[\"核对设备名称与编号\"]");
        return ticket;
    }
}
