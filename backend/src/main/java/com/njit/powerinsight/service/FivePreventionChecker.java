package com.njit.powerinsight.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 五防规则引擎与操作序列数字预演。
 *
 * <p>不是简单地搜索“出现过某个关键词”，而是按执行顺序维护断路器、隔离开关、
 * 接地措施和验电状态。大模型负责生成草稿，本引擎负责确定性复核；任何不安全
 * 序列都不能签发。本工具只做管理规则校核，不能替代现场联锁、调度命令和人工确认。
 */
public final class FivePreventionChecker {

    private FivePreventionChecker() {
    }

    /** 单条校验结果。 */
    public static final class CheckItem {
        private final String name;
        private final boolean pass;
        private final String detail;

        public CheckItem(String name, boolean pass, String detail) {
            this.name = name;
            this.pass = pass;
            this.detail = detail;
        }

        public String getName() {
            return name;
        }

        public boolean isPass() {
            return pass;
        }

        public String getDetail() {
            return detail;
        }
    }

    private static final String R1 = "防止误分、误合断路器";
    private static final String R2 = "防止带负荷拉、合隔离开关";
    private static final String R3 = "防止带电挂（合）接地线（接地刀闸）";
    private static final String R4 = "防止带接地线（接地刀闸）合闸送电";
    private static final String R5 = "防止误入带电间隔";

    /** 对操作步骤序列执行五项确定性校验。 */
    public static List<CheckItem> check(List<String> steps) {
        List<String> safe = sanitize(steps);
        List<CheckItem> items = new ArrayList<>();

        boolean verified = safe.stream().anyMatch(s ->
                s.contains("核对") && (s.contains("名称") || s.contains("编号") || s.contains("双重")));
        items.add(new CheckItem(R1, verified,
                verified ? "含操作前核对设备名称编号步骤" : "缺少操作前「核对设备名称与编号」步骤"));

        // R2：按顺序推进状态；断路器重新合位后，旧的“已分闸”记录不再有效。
        boolean r2pass = true;
        String r2detail = "未涉及隔离开关操作，规则空满足";
        boolean breakerOpen = false;
        boolean hasIsolator = false;
        for (int i = 0; i < safe.size(); i++) {
            String s = safe.get(i);
            if (isIsolator(s)) {
                hasIsolator = true;
                if (!breakerOpen) {
                    r2pass = false;
                    r2detail = "第 " + (i + 1) + " 步拉合隔离开关时断路器未处于分位";
                    break;
                }
            }
            if (opensBreaker(s)) {
                breakerOpen = true;
            } else if (closesBreaker(s)) {
                breakerOpen = false;
            }
        }
        if (r2pass && hasIsolator) {
            r2detail = "按步骤状态推演，隔离开关操作时断路器均处于分位";
        }
        items.add(new CheckItem(R2, r2pass, r2detail));

        // R3：每次接地前必须有有效验电；拆接地后再次接地需要重新验电。
        boolean r3pass = true;
        String r3detail = "未涉及接地措施，规则空满足";
        boolean voltageVerified = false;
        boolean grounded = false;
        boolean hasGround = false;
        for (int i = 0; i < safe.size(); i++) {
            String s = safe.get(i);
            if (verifiesVoltage(s)) {
                voltageVerified = true;
            }
            if (addsGround(s)) {
                hasGround = true;
                if (!voltageVerified || grounded) {
                    r3pass = false;
                    r3detail = grounded ? "第 " + (i + 1) + " 步重复合接地措施，缺少状态确认"
                            : "第 " + (i + 1) + " 步接地措施前未先验电";
                    break;
                }
                grounded = true;
            } else if (removesGround(s)) {
                grounded = false;
                voltageVerified = false;
            }
        }
        if (r3pass && hasGround) {
            r3detail = "每次接地措施均在有效验电之后执行";
        }
        items.add(new CheckItem(R3, r3pass, r3detail));

        // R4：跟踪当前接地状态，而不是只检查历史上是否出现过“拆接地”。
        boolean r4pass = true;
        String r4detail = "未涉及带接地送电风险，规则空满足";
        boolean groundPresent = false;
        boolean sawGround = false;
        for (int i = 0; i < safe.size(); i++) {
            String s = safe.get(i);
            if (addsGround(s)) {
                groundPresent = true;
                sawGround = true;
            } else if (removesGround(s)) {
                groundPresent = false;
            }
            if (energizes(s) && groundPresent) {
                r4pass = false;
                r4detail = "第 " + (i + 1) + " 步恢复送电时仍存在接地措施";
                break;
            }
        }
        if (r4pass && sawGround) {
            r4detail = "按步骤状态推演，送电前接地措施已全部拆除";
        }
        items.add(new CheckItem(R4, r4pass, r4detail));

        boolean fenced = safe.stream().anyMatch(s ->
                s.contains("遮栏") || s.contains("标示牌") || s.contains("监护"));
        items.add(new CheckItem(R5, fenced,
                fenced ? "含遮栏/标示牌/监护等防误入措施" : "缺少「装设遮栏、悬挂标示牌、专人监护」措施"));
        return items;
    }

    /** 全部通过才允许签发；空票或残缺校验结果一律拒绝。 */
    public static boolean allPassed(List<CheckItem> items) {
        return items != null && items.size() == 5 && items.stream().allMatch(CheckItem::isPass);
    }

    /**
     * 操作序列数字预演：返回每一步的动作、设备状态快照和风险定位。
     * 初始态仅用于停电检修预演，在前端明确展示，避免被误认为实时遥信。
     */
    public static Map<String, Object> rehearse(List<String> steps) {
        List<String> safe = sanitize(steps);
        Map<String, Object> initial = state("合位", "合位", "分位", false, false);
        boolean breakerOpen = false;
        boolean isolatorOpen = false;
        boolean groundPresent = false;
        boolean voltageVerified = false;
        boolean fenced = false;
        List<Map<String, Object>> timeline = new ArrayList<>();
        int riskCount = 0;

        for (int i = 0; i < safe.size(); i++) {
            String s = safe.get(i);
            String risk = null;
            String action = "状态核对/作业记录";
            if (verifiesVoltage(s)) {
                voltageVerified = true;
                action = "验明无电压";
            }
            if (isIsolator(s) && !breakerOpen) {
                risk = "带负荷拉合隔离开关风险：断路器当前不在分位";
            }
            if (addsGround(s) && (!voltageVerified || groundPresent)) {
                risk = groundPresent ? "重复装设接地措施，当前状态不一致" : "带电接地风险：本步前未完成有效验电";
            }
            if (energizes(s) && groundPresent) {
                risk = "带接地送电风险：必须先拆除全部接地措施";
            }

            if (opensBreaker(s)) {
                breakerOpen = true;
                voltageVerified = false;
                action = "断路器分闸";
            } else if (closesBreaker(s)) {
                breakerOpen = false;
                voltageVerified = false;
                action = "断路器合闸";
            }
            if (isIsolator(s)) {
                isolatorOpen = s.contains("拉开") || (s.contains("拉") && !s.contains("合"));
                action = isolatorOpen ? "隔离开关分闸" : "隔离开关合闸";
            }
            if (addsGround(s)) {
                groundPresent = true;
                action = "装设接地措施";
            } else if (removesGround(s)) {
                groundPresent = false;
                voltageVerified = false;
                action = "拆除接地措施";
            }
            if (s.contains("遮栏") || s.contains("标示牌") || s.contains("监护")) {
                fenced = true;
                if ("状态核对/作业记录".equals(action)) {
                    action = "布置现场安全措施";
                }
            }
            if (risk != null) {
                riskCount++;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("index", i);
            item.put("step", s);
            item.put("action", action);
            item.put("state", state(breakerOpen ? "分位" : "合位", isolatorOpen ? "分位" : "合位",
                    groundPresent ? "合位/已装设" : "分位/已拆除", voltageVerified, fenced));
            item.put("risk", risk);
            timeline.add(item);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("assumption", "停电检修预演初始态：断路器合位、隔离开关合位、接地分位；非实时遥信");
        result.put("initialState", initial);
        result.put("steps", timeline);
        result.put("riskCount", riskCount);
        result.put("fiveCheck", check(safe));
        result.put("passed", riskCount == 0 && allPassed(check(safe)));
        result.put("boundary", "预演用于票面逻辑复核，不替代现场五防联锁、调度许可与双人确认");
        return result;
    }

    private static Map<String, Object> state(String breaker, String isolator, String ground,
                                             boolean voltageVerified, boolean fenced) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("breaker", breaker);
        state.put("isolator", isolator);
        state.put("ground", ground);
        state.put("voltageVerified", voltageVerified);
        state.put("fenced", fenced);
        return state;
    }

    private static List<String> sanitize(List<String> steps) {
        List<String> safe = new ArrayList<>();
        if (steps != null) {
            for (String step : steps) {
                safe.add(step == null ? "" : step.trim());
            }
        }
        return safe;
    }

    private static boolean opensBreaker(String s) {
        return s.contains("断路器") && (s.contains("断开") || s.contains("拉开") || s.contains("分闸"));
    }

    private static boolean closesBreaker(String s) {
        return s.contains("断路器") && (s.contains("合上") || s.contains("合闸"));
    }

    private static boolean isIsolator(String s) {
        return (s.contains("拉") || s.contains("合"))
                && (s.contains("刀闸") || s.contains("隔离开关")) && !s.contains("接地");
    }

    private static boolean verifiesVoltage(String s) {
        return s.contains("验电") || s.contains("验明");
    }

    private static boolean addsGround(String s) {
        return (s.contains("挂") && s.contains("接地"))
                || (s.contains("合上") && s.contains("接地刀闸"));
    }

    private static boolean removesGround(String s) {
        return (s.contains("拆") && s.contains("接地"))
                || (s.contains("拉开") && s.contains("接地刀闸"));
    }

    private static boolean energizes(String s) {
        return closesBreaker(s) || s.contains("送电");
    }
}
