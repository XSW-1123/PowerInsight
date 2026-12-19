"""两票工具测试：步骤模板生成 + 五防顺序自洽。

模板生成的步骤必须天然通过五防语义自检（顺序即规则）：
用与后端 FivePreventionChecker 等价的轻量断言验证关键顺序约束。
"""
from app.tools.ticket import (
    generate_operation_steps,
    generate_work_items,
)


def _index(steps, *keywords):
    for i, s in enumerate(steps):
        if all(k in s for k in keywords):
            return i
    return -1


class TestOperationSteps:
    def test_switchgear_template_order(self):
        steps = generate_operation_steps("SWITCHGEAR", "1号高压开关柜", "停电检修")
        # 核对在断路器之前
        assert 0 <= _index(steps, "核对") < _index(steps, "断路器", "断开")
        # 断断路器在拉隔离开关之前（防止带负荷拉刀闸）
        assert _index(steps, "断路器", "断开") < _index(steps, "隔离开关", "拉开")
        # 验电在接地刀闸之前（防止带电合接地刀闸）
        assert _index(steps, "验明") < _index(steps, "接地刀闸", "合上")
        # 拆接地/拉接地刀闸在恢复送电之前（防止带接地送电）
        assert _index(steps, "接地刀闸", "拉开") < _index(steps, "恢复送电")
        # 含遮栏/标示牌/监护（防止误入带电间隔）
        assert any("遮栏" in s and "标示牌" in s and "监护" in s for s in steps)

    def test_transformer_template_order(self):
        steps = generate_operation_steps("TRANSFORMER", "1号干式变压器", "更换温控器")
        assert _index(steps, "核对") == 0
        assert _index(steps, "验明") < _index(steps, "挂接地线")
        assert _index(steps, "拆除临时接地线") < _index(steps, "恢复送电")

    def test_unknown_type_falls_back_to_default(self):
        steps = generate_operation_steps("UNKNOWN", "", "")
        assert len(steps) >= 6
        assert "目标设备" in steps[0]

    def test_device_name_injected(self):
        steps = generate_operation_steps("SWITCHGEAR", "2号高压开关柜", "检修")
        assert all("2号高压开关柜" in s or "{device}" not in s for s in steps)


class TestWorkItems:
    def test_work_items_cover_safety_measures(self):
        items = generate_work_items("1号变压器", "清扫维护")
        assert any("验电" in s for s in items)
        assert any("遮栏" in s for s in items)
        assert any("监护" in s for s in items)
