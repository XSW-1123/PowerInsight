package com.njit.powerinsight.service;

import com.njit.powerinsight.entity.Defect;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link DefectService} 相似案例评分与 {@link TicketService} 逐项执行规则的单元测试。
 */
class SimilarityAndStepRuleTest {

    private static Defect defect(String type, Long deviceId, String level, String desc, String status) {
        Defect d = new Defect();
        d.setDefectType(type);
        d.setDeviceId(deviceId);
        d.setDefectLevel(level);
        d.setDescription(desc);
        d.setStatus(status);
        return d;
    }

    @Test
    void same_type_and_device_should_score_higher_than_unrelated() {
        Defect target = defect("SWITCH_MISPLACE", 4L, "SERIOUS", "接地刀闸位置异常 机械连锁卡涩", "OPEN");
        Defect close = defect("SWITCH_MISPLACE", 4L, "SERIOUS", "接地刀闸指示位置异常 连锁卡涩", "CLOSED");
        Defect far = defect("RUST", 8L, "GENERAL", "柜门铰链锈蚀", "CLOSED");
        int sClose = DefectService.similarityScore(target, "SWITCHGEAR", close, "SWITCHGEAR");
        int sFar = DefectService.similarityScore(target, "SWITCHGEAR", far, "CABINET");
        assertThat(sClose).isGreaterThan(sFar);
        assertThat(sClose).isGreaterThanOrEqualTo(75);
    }

    @Test
    void text_overlap_should_be_deterministic() {
        assertThat(DefectService.textOverlap("接地刀闸位置异常", "接地刀闸指示异常")).isGreaterThan(0);
        assertThat(DefectService.textOverlap("", "任意描述")).isZero();
        assertThat(DefectService.textOverlap("完全不同的内容", "another text")).isZero();
    }

    @Test
    void unrelated_case_should_not_pass_similarity_threshold() {
        Defect target = defect("RUST", 1L, "GENERAL", "外壳锈蚀", "OPEN");
        Defect other = defect("READING_ANOMALY", 9L, "CRITICAL", "电压越限", "CLOSED");
        assertThat(DefectService.similarityScore(target, "TRANSFORMER", other, "METER")).isLessThan(25);
    }

    @Test
    void next_required_index_should_follow_confirmed_logs() {
        assertThat(TicketService.nextRequiredIndex(null)).isZero();
        assertThat(TicketService.nextRequiredIndex("[]")).isZero();
        assertThat(TicketService.nextRequiredIndex("[{\"index\":0,\"at\":\"x\",\"operator\":\"a\"}]")).isEqualTo(1);
        assertThat(TicketService.nextRequiredIndex(
                "[{\"index\":0,\"at\":\"x\",\"operator\":\"a\"},{\"index\":1,\"at\":\"y\",\"operator\":\"a\"}]"))
                .isEqualTo(2);
    }

    @Test
    void parse_steps_should_recover_chinese_steps() {
        String json = "[\"核对设备名称与编号\",\"断开断路器\",\"验电后合上接地刀闸\"]";
        List<String> steps = TicketService.parseSteps(json);
        assertThat(steps).containsExactly("核对设备名称与编号", "断开断路器", "验电后合上接地刀闸");
        assertThat(TicketService.parseSteps(null)).isEmpty();
    }

    @Test
    void ticket_qualified_rate_should_survive_mysql_json_canonical_spaces() {
        // MySQL JSON 列回读会插入空格（"pass": true）；旧实现精确匹配会误算为不合格
        com.njit.powerinsight.entity.Ticket t = new com.njit.powerinsight.entity.Ticket();
        t.setFiveCheck("[{\"name\": \"防止误分、误合断路器\", \"pass\": true},"
                + "{\"name\": \"防止带负荷拉、合隔离开关\", \"pass\": true},"
                + "{\"name\": \"防止带电挂（合）接地线（接地刀闸）\", \"pass\": true},"
                + "{\"name\": \"防止带接地线（接地刀闸）合闸送电\", \"pass\": true},"
                + "{\"name\": \"防止误入带电间隔\", \"pass\": true}]");
        assertThat(DashboardService.ticketQualified(t)).isTrue();

        t.setFiveCheck(t.getFiveCheck().replace("\"pass\": true", "\"pass\": false"));
        assertThat(DashboardService.ticketQualified(t)).isFalse();

        t.setFiveCheck("[{\"name\": \"防止误分、误合断路器\", \"pass\": true}]");
        assertThat(DashboardService.ticketQualified(t)).isFalse();
    }
}