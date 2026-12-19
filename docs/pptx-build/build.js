/* 智巡电务 · 参赛 PPT 生成脚本（pptxgenjs） */
const pptxgen = require("pptxgenjs");

const pres = new pptxgen();
pres.layout = "LAYOUT_WIDE"; // 13.33 × 7.5
pres.author = "智巡电务团队";
pres.title = "智巡电务 · 校园配电房智能运维 Agent";

const W = 13.33, H = 7.5, M = 0.55;
const INK = "0D1B2A";        // 深墨蓝（封面/结尾底色）
const INK2 = "13273B";       // 深墨蓝浅一档（封面卡片）
const PRIMARY = "1B3B5F";    // 主色
const PRI2 = "2E5A8F";       // 主色亮一档
const TINT = "EEF3F8";       // 主色极浅底
const ACCENT = "F0A500";     // 电力琥珀（点缀）
const TEXT = "17222E";
const MUTED = "5B6B7B";
const LINE = "D9E2EA";
const F = "微软雅黑";

const bu = () => ({ code: "2022", indent: 12 });

function pageBase(s, title, sub, pageNo) {
  s.background = { color: "FFFFFF" };
  s.addText(title, { x: M, y: 0.42, w: W - 2 * M, h: 0.62, fontSize: 30, bold: true,
    color: TEXT, fontFace: F, margin: 0 });
  if (sub) s.addText(sub, { x: M, y: 1.04, w: W - 2 * M, h: 0.36, fontSize: 14,
    color: MUTED, fontFace: F, margin: 0 });
  s.addText(String(pageNo).padStart(2, "0"), { x: W - 1.0, y: H - 0.52, w: 0.5, h: 0.3,
    fontSize: 12, color: MUTED, fontFace: F, align: "right", margin: 0 });
  s.addText("智巡电务 · 2026 华为开发者大赛", { x: M, y: H - 0.52, w: 4, h: 0.3,
    fontSize: 10, color: "9AA9B5", fontFace: F, margin: 0 });
}

function bigStat(s, x, y, w, num, label, color) {
  s.addText(num, { x, y, w, h: 0.9, fontSize: 54, bold: true, color: color || PRIMARY,
    fontFace: F, margin: 0 });
  s.addText(label, { x, y: y + 0.92, w, h: 0.34, fontSize: 13, color: MUTED, fontFace: F, margin: 0 });
}

/* ---------- S1 封面 ---------- */
let s = pres.addSlide();
s.background = { color: INK };
// 右侧真实取证图（有界区域，cover 裁切）
s.addImage({ path: "img-evidence.jpg", x: 8.0, y: 0, w: 5.33, h: 7.5,
  sizing: { type: "cover", w: 5.33, h: 7.5 } });
s.addShape(pres.shapes.RECTANGLE, { x: 8.0, y: 0, w: 5.33, h: 7.5,
  fill: { color: INK, transparency: 42 } });
s.addText("系统真实输出 · 检测框取证图", { x: 8.35, y: 6.78, w: 4.6, h: 0.34,
  fontSize: 12, color: "C8D4E0", fontFace: F, margin: 0 });
s.addText("智巡电务", { x: M, y: 1.7, w: 7.2, h: 1.15, fontSize: 60, bold: true,
  color: "FFFFFF", fontFace: F, margin: 0 });
s.addText("校园配电房智能运维 Agent 应用", { x: M, y: 2.92, w: 7.2, h: 0.55,
  fontSize: 24, bold: true, color: ACCENT, fontFace: F, margin: 0 });
s.addText("一句话驱动「巡检 → 识别 → 诊断 → 开单」全流程闭环", {
  x: M, y: 3.62, w: 7.0, h: 0.4, fontSize: 15, color: "B9C6D2", fontFace: F, margin: 0 });
s.addText([
  { text: "自主任务循环 · 三通道视觉 · 电力 RAG · 标准 MCP", options: { breakLine: true } },
], { x: M, y: 4.18, w: 7.0, h: 0.4, fontSize: 14, color: "7E93A8", fontFace: F, margin: 0 });
s.addShape(pres.shapes.LINE, { x: M, y: 6.35, w: 6.6, h: 0, line: { color: "2A3F55", width: 1 } });
s.addText("2026 华为开发者大赛 · 码道（CodeArts）代码智能体 Agent 创新赛", {
  x: M, y: 6.52, w: 7.2, h: 0.34, fontSize: 13, color: "B9C6D2", fontFace: F, margin: 0 });
s.addText("南京工程学院", { x: M, y: 6.9, w: 7.2, h: 0.34, fontSize: 12,
  color: "7E93A8", fontFace: F, margin: 0 });

/* ---------- S2 痛点 ---------- */
s = pres.addSlide();
pageBase(s, "校园配电房运维的三个真问题", "来自真实巡检 SOP 与值班记录的问题画像", 2);
const pains = [
  ["01", "巡检靠腿、判断靠眼", "每台设备「先外观、再测温、后读表」，规程四步全人工执行；红外判据、三相平衡判定依赖老师傅经验"],
  ["02", "缺陷发现滞后", "隐患苗头（锈蚀、渗油、热点）肉眼难辨，等看得见往往已接近故障；夜间与汛期巡检盲区更大"],
  ["03", "三本账对不上", "巡检记录、缺陷台账、维修工单分散维护，闭环靠催办，「发现—定级—处置—验收」链路常断在纸面上"],
];
pains.forEach((p, i) => {
  const y = 1.62 + i * 1.62;
  s.addText(p[0], { x: M, y: y - 0.12, w: 1.15, h: 0.85, fontSize: 44, bold: true,
    color: ACCENT, fontFace: F, margin: 0 });
  s.addText(p[1], { x: M + 1.25, y, w: 6.9, h: 0.42, fontSize: 19, bold: true,
    color: TEXT, fontFace: F, margin: 0 });
  s.addText(p[2], { x: M + 1.25, y: y + 0.46, w: 6.9, h: 0.75, fontSize: 13.5,
    color: MUTED, fontFace: F, margin: 0 });
  if (i < 2) s.addShape(pres.shapes.LINE, { x: M + 1.25, y: y + 1.36, w: 6.9, h: 0,
    line: { color: LINE, width: 1 } });
});
// 右侧场景卡
s.addShape(pres.shapes.ROUNDED_RECTANGLE, { x: 9.1, y: 1.62, w: 3.7, h: 4.7,
  fill: { color: TINT }, rectRadius: 0.06 });
s.addImage({ path: "img-switch.jpg", x: 9.38, y: 1.92, w: 3.14, h: 2.36,
  sizing: { type: "cover", w: 3.14, h: 2.36 } });
s.addText("巡检员每天面对的设备面板", { x: 9.38, y: 4.36, w: 3.14, h: 0.3,
  fontSize: 11.5, color: MUTED, fontFace: F, margin: 0 });
s.addText("「巡检 10 台设备、每台 4 步、至少 2 张照片」——传统方式一次全站巡检约 30 分钟起，且无法 7×24 小时盯守。", {
  x: 9.38, y: 4.72, w: 3.14, h: 1.4, fontSize: 12.5, color: TEXT, fontFace: F, margin: 0 });

/* ---------- S3 方案总览 ---------- */
s = pres.addSlide();
pageBase(s, "方案总览：一句话驱动的完整闭环", "Agent 应用形态，而非又一个录入型管理系统", 3);
const steps = ["用户说话", "任务拆解", "识别·诊断", "落库·开单", "报告闭环"];
steps.forEach((t, i) => {
  const x = M + i * 2.47, w = 2.15;
  s.addShape(pres.shapes.CHEVRON, { x, y: 1.75, w, h: 0.85,
    fill: { color: i === 4 ? PRIMARY : (i % 2 ? PRI2 : PRIMARY) } });
  s.addText(t, { x: x + 0.3, y: 1.75, w: w - 0.3, h: 0.85, fontSize: 13.5, bold: true,
    color: "FFFFFF", fontFace: F, align: "center", valign: "middle", margin: 0 });
});
s.addText([
  { text: "四模块业务闭环：", options: { bold: true, color: TEXT } },
  { text: "设备台账 / 巡检任务 / 缺陷管理 / 工单闭环——AI 的每一步都落到真实业务数据上", options: { color: MUTED } },
], { x: M, y: 3.05, w: W - 2 * M, h: 0.4, fontSize: 15, fontFace: F, margin: 0 });
const feats = [
  ["自主任务循环", "LLM 在 8 个工具中自主决策调用序列，每步产生真实轨迹，答案逐 token 流出"],
  ["三通道视觉", "自研 YOLOv8（毫秒级+取证图）× 多模态大模型 × 红外温差判据，互为印证"],
  ["电力 RAG + 记忆", "71 块规程语料混合检索；会话记忆支撑「把刚才的缺陷开单」"],
  ["标准 MCP 服务端", "官方 SDK 实现，任何 MCP 客户端可直接接入复用系统能力"],
];
feats.forEach((f, i) => {
  const x = M + (i % 2) * 6.2, y = 3.72 + Math.floor(i / 2) * 1.42;
  s.addShape(pres.shapes.ROUNDED_RECTANGLE, { x, y, w: 5.95, h: 1.22,
    fill: { color: TINT }, rectRadius: 0.05 });
  s.addText(f[0], { x: x + 0.24, y: y + 0.12, w: 5.5, h: 0.34, fontSize: 15, bold: true,
    color: PRIMARY, fontFace: F, margin: 0 });
  s.addText(f[1], { x: x + 0.24, y: y + 0.5, w: 5.5, h: 0.62, fontSize: 12.5,
    color: MUTED, fontFace: F, margin: 0 });
});

/* ---------- S4 系统架构 ---------- */
s = pres.addSlide();
pageBase(s, "系统架构", "四个服务组件，全部可 docker compose 一键部署", 4);
function box(x, y, w, h, title, desc, dark) {
  s.addShape(pres.shapes.ROUNDED_RECTANGLE, { x, y, w, h,
    fill: { color: dark ? PRIMARY : "FFFFFF" }, rectRadius: 0.05,
    line: { color: dark ? PRIMARY : LINE, width: 1 },
    shadow: { type: "outer", color: "1B3B5F", blur: 5, offset: 2, angle: 90, opacity: 0.12 } });
  s.addText(title, { x: x + 0.15, y: y + 0.1, w: w - 0.3, h: 0.34, fontSize: 14, bold: true,
    color: dark ? "FFFFFF" : PRIMARY, fontFace: F, margin: 0 });
  s.addText(desc, { x: x + 0.15, y: y + 0.46, w: w - 0.3, h: h - 0.6, fontSize: 11,
    color: dark ? "C9D6E2" : MUTED, fontFace: F, margin: 0 });
}
function arrow(x1, y1, x2, y2) {
  s.addShape(pres.shapes.LINE, { x: x1, y: y1, w: x2 - x1, h: y2 - y1,
    line: { color: PRI2, width: 1.5, endArrowType: "triangle" } });
}
box(M, 1.7, 3.3, 1.5, "前端 · Vue3 + Element Plus", "智能工作台 / 运维看板 / 数据大屏\nSSE 流式渲染 · 图片上传 · 一次接线图", true);
box(M, 4.35, 3.3, 1.5, "Java 后端 · Spring Boot", "台账 / 巡检 / 缺陷 / 工单 / 看板聚合\n统一 Token 鉴权 · 角色权限 · 文件上传", true);
box(4.85, 1.7, 3.5, 1.5, "AI 微服务 · FastAPI", "自主任务循环（ReAct）· 电力 RAG\n会话记忆 · 多模态识别 · 标准 MCP 端点", true);
box(4.85, 4.35, 3.5, 1.5, "YOLOv8 推理服务", "自研微调模型 · 检测框取证图\n独立部署 · 可替换边缘推理（ONNX）", true);
box(9.35, 1.7, 3.45, 1.5, "MySQL 8", "业务库 5 表 · 演示数据 30 天动态化\n编号并发安全 · 状态机校验", false);
box(9.35, 4.35, 3.45, 1.5, "外部模型通道", "多模态大模型（OpenAI 兼容）\n华为云 OCR（SDK-HMAC-SHA256 签名）", false);
arrow(3.85, 2.45, 4.85, 2.45);      // 前端 → AI（SSE 直连）
arrow(6.6, 3.2, 6.6, 4.35);         // AI → YOLO 推理服务
arrow(2.2, 3.2, 2.2, 4.35);         // 前端 → Java 后端（REST）
s.addText("前端 ↔ AI 服务：SSE 直连流式　|　AI 服务 ↔ 后端：服务令牌（X-Service-Token）调用业务工具，经后端读写 MySQL　|　检测框/仪表读数图片统一由后端静态托管", {
  x: M, y: 6.15, w: W - 2 * M, h: 0.4, fontSize: 11.5, color: MUTED, fontFace: F, margin: 0 });

/* ---------- S5 自主任务循环 ---------- */
s = pres.addSlide();
pageBase(s, "AI 核心 ① 自主任务循环（真 ReAct）", "不是意图路由，也不是事后贴标签的「伪轨迹」", 5);
s.addText("8", { x: M, y: 1.62, w: 1.6, h: 1.1, fontSize: 66, bold: true, color: ACCENT, fontFace: F, margin: 0 });
s.addText("个原子工具供 LLM 自主决策", { x: M, y: 2.68, w: 4.4, h: 0.36, fontSize: 14,
  color: MUTED, fontFace: F, margin: 0 });
s.addText([
  { text: "台账查询 / 设备详情 / 视觉识别 / 红外分析", options: { bullet: bu(), breakLine: true } },
  { text: "规程检索 / 缺陷上报 / 工单创建 / 工单查询", options: { bullet: bu(), breakLine: true } },
  { text: "每步轨迹 = 模型叙述 + 真实工具返回 + 真实耗时", options: { bullet: bu(), breakLine: true } },
  { text: "工具报错回喂模型自我纠错，超步数自动回退规则兜底", options: { bullet: bu() } },
], { x: M, y: 3.2, w: 5.4, h: 2.2, fontSize: 14, color: TEXT, fontFace: F,
  paraSpaceAfter: 8, margin: 0 });
// 右侧轨迹示意（复刻 UI 轨迹样式）
s.addShape(pres.shapes.ROUNDED_RECTANGLE, { x: 6.45, y: 1.62, w: 6.35, h: 4.9,
  fill: { color: "10233A" }, rectRadius: 0.06 });
s.addText("执行轨迹 · 真实记录（节选）", { x: 6.75, y: 1.84, w: 5.8, h: 0.34,
  fontSize: 12.5, bold: true, color: "8FB3D9", fontFace: F, margin: 0 });
const traces = [
  ["任务调度", "识别巡检意图，进入自主规划模式", "12ms"],
  ["巡检调度", "query_devices → 返回 10 台设备", "18ms"],
  ["缺陷识别", "vision_detect → 锈蚀 0.82（取证图已存）", "21ms"],
  ["智能诊断", "kb_search → 《设备锈蚀与漏油处置》", "9ms"],
  ["工单处理", "create_work_order → WO-20261025-021", "24ms"],
];
traces.forEach((t, i) => {
  const y = 2.3 + i * 0.82;
  s.addShape(pres.shapes.ROUNDED_RECTANGLE, { x: 6.75, y, w: 5.75, h: 0.66,
    fill: { color: "16304C" }, rectRadius: 0.04 });
  s.addText(t[0], { x: 6.95, y: y + 0.08, w: 1.15, h: 0.5, fontSize: 11.5, bold: true,
    color: ACCENT, fontFace: F, margin: 0, valign: "middle" });
  s.addText(t[1], { x: 8.14, y: y + 0.08, w: 3.7, h: 0.5, fontSize: 11.5,
    color: "D5E1EC", fontFace: F, margin: 0, valign: "middle" });
  s.addText(t[2], { x: 11.9, y: y + 0.08, w: 0.5, h: 0.5, fontSize: 10,
    color: "6E86A0", fontFace: F, margin: 0, valign: "middle", align: "right" });
});

/* ---------- S6 三通道视觉 ---------- */
s = pres.addSlide();
pageBase(s, "AI 核心 ② 三通道视觉体系", "快、真、准互为印证——不赌单一模型", 6);
const chans = [
  ["自研 YOLOv8 微调", "半合成数据集 + GPU 微调\n毫秒级检测 · 检测框取证图\n可导出 ONNX 边缘部署", "mAP50 0.995"],
  ["多模态大模型", "任意真实照片开放识别\n结构化 JSON 输出\n无法辨认时如实提示人工复核", "开放兜底"],
  ["红外伪彩判据", "热点定位 + 相对温差分级\n规程判据代码化 · 纯离线\n辅助定位、人工复核定级", "确定性"],
];
chans.forEach((c, i) => {
  const x = M + i * 2.6;
  s.addShape(pres.shapes.ROUNDED_RECTANGLE, { x, y: 1.62, w: 2.4, h: 4.9,
    fill: { color: i === 0 ? TINT : "FFFFFF" }, rectRadius: 0.05,
    line: { color: LINE, width: 1 } });
  s.addText(c[0], { x: x + 0.18, y: 1.8, w: 2.05, h: 0.62, fontSize: 14.5, bold: true,
    color: PRIMARY, fontFace: F, margin: 0 });
  s.addText(c[1], { x: x + 0.18, y: 2.5, w: 2.05, h: 1.7, fontSize: 11.5,
    color: MUTED, fontFace: F, margin: 0 });
  s.addText(c[2], { x: x + 0.18, y: 4.3, w: 2.05, h: 0.7, fontSize: i === 0 ? 26 : 20,
    bold: true, color: i === 0 ? ACCENT : PRI2, fontFace: F, margin: 0, valign: "middle" });
  if (i === 0) s.addText("Precision 0.994 · Recall 1.0", { x: x + 0.18, y: 5.0, w: 2.05,
    h: 0.3, fontSize: 10.5, color: MUTED, fontFace: F, margin: 0 });
});
// 右侧真实输出图
s.addImage({ path: "img-evidence.jpg", x: 8.5, y: 1.62, w: 4.3, h: 2.42,
  sizing: { type: "cover", w: 4.3, h: 2.42 } });
s.addText("系统真实输出：检测框 + 中文标签 + 置信度（取证图）", { x: 8.5, y: 4.08, w: 4.3,
  h: 0.3, fontSize: 11, color: MUTED, fontFace: F, margin: 0 });
s.addImage({ path: "img-ir.jpg", x: 8.5, y: 4.48, w: 4.3, h: 2.04,
  sizing: { type: "cover", w: 4.3, h: 2.04 } });
s.addText("红外伪彩热点定位（相对温差 0.52 → 危急预分级）", { x: 8.5, y: 6.54, w: 4.3,
  h: 0.3, fontSize: 11, color: MUTED, fontFace: F, margin: 0 });
s.addText("指标来源：defect-model/weights/metrics.json（训练可复现，seed=42）", {
  x: M, y: 6.7, w: 7.6, h: 0.3, fontSize: 10.5, color: "9AA9B5", fontFace: F, margin: 0 });

/* ---------- S7 RAG + 记忆 ---------- */
s = pres.addSlide();
pageBase(s, "AI 核心 ③ 电力 RAG 与会话记忆", "回答有出处，追问有记性", 7);
bigStat(s, M, 1.7, 2.2, "71", "块规程知识（9 份文档）");
s.addText([
  { text: "BM25 + 向量语义双路检索，RRF 融合排序", options: { bullet: bu(), breakLine: true } },
  { text: "检索为空自动改写关键词重试（轨迹可见）", options: { bullet: bu(), breakLine: true } },
  { text: "回答必须引用规程来源与处置时限", options: { bullet: bu(), breakLine: true } },
  { text: "语料涵盖五防/红外判据/缺陷定级/事故案例", options: { bullet: bu() } },
], { x: M + 2.4, y: 1.78, w: 4.6, h: 2.4, fontSize: 13.5, color: TEXT, fontFace: F,
  paraSpaceAfter: 8, margin: 0 });
s.addShape(pres.shapes.LINE, { x: M, y: 4.42, w: W - 2 * M, h: 0, line: { color: LINE, width: 1 } });
s.addText("会话记忆：跨轮次的任务连续性", { x: M, y: 4.62, w: 6, h: 0.4, fontSize: 17,
  bold: true, color: PRIMARY, fontFace: F, margin: 0 });
s.addText([
  { text: "「把刚才的缺陷开单」→ 复用记忆中的缺陷编号直接生成工单", options: { bullet: bu(), breakLine: true } },
  { text: "「刚才巡检结果怎么样」→ 基于记忆秒答，含单据编号与处置情况", options: { bullet: bu(), breakLine: true } },
  { text: "记忆步骤在轨迹中可见（memory_recall），可审计", options: { bullet: bu() } },
], { x: M, y: 5.12, w: 8.4, h: 1.5, fontSize: 13.5, color: TEXT, fontFace: F,
  paraSpaceAfter: 8, margin: 0 });
s.addShape(pres.shapes.ROUNDED_RECTANGLE, { x: 9.7, y: 1.7, w: 3.1, h: 2.5,
  fill: { color: TINT }, rectRadius: 0.06 });
s.addText("检索流程", { x: 9.92, y: 1.88, w: 2.6, h: 0.32, fontSize: 13, bold: true,
  color: PRIMARY, fontFace: F, margin: 0 });
s.addText("问题 → 分词检索 → 空结果？\n  → 改写关键词重试一次\n  → RRF 融合排序\n→ 引用规程片段作答", {
  x: 9.92, y: 2.26, w: 2.7, h: 1.8, fontSize: 12, color: MUTED, fontFace: F, margin: 0 });

/* ---------- S8 MCP ---------- */
s = pres.addSlide();
pageBase(s, "AI 核心 ④ 标准 MCP 服务端", "官方 SDK 实现 · Streamable HTTP · 任意客户端可接入", 8);
s.addText("/v1/mcp", { x: M, y: 1.62, w: 4.2, h: 0.95, fontSize: 52, bold: true,
  color: PRIMARY, fontFace: "Consolas", margin: 0 });
s.addText("本系统既是面向值班员的 Agent 应用，也是可被其他智能体编排调用的「工具提供方」", {
  x: M, y: 2.66, w: 6.2, h: 0.7, fontSize: 14.5, color: TEXT, fontFace: F, margin: 0 });
const tools = ["query_devices — 查询设备台账", "kb_search — 规程知识库检索",
  "report_defect — 缺陷上报", "create_work_order — 工单创建", "list_work_orders — 工单查询"];
tools.forEach((t, i) => {
  const y = 3.62 + i * 0.56;
  s.addShape(pres.shapes.ROUNDED_RECTANGLE, { x: M, y, w: 5.9, h: 0.46,
    fill: { color: TINT }, rectRadius: 0.04 });
  s.addText(t, { x: M + 0.2, y, w: 5.5, h: 0.46, fontSize: 12.5, color: TEXT,
    fontFace: "Consolas", margin: 0, valign: "middle" });
});
// 右侧实测卡
s.addShape(pres.shapes.ROUNDED_RECTANGLE, { x: 7.1, y: 1.7, w: 5.7, h: 4.6,
  fill: { color: "10233A" }, rectRadius: 0.06 });
s.addText("实测记录（官方 Python 客户端）", { x: 7.4, y: 1.92, w: 5.1, h: 0.34,
  fontSize: 12.5, bold: true, color: "8FB3D9", fontFace: F, margin: 0 });
s.addText([
  { text: ">>> connect http://<host>:8000/v1/mcp", options: { color: "6E86A0", breakLine: true } },
  { text: "initialize          → OK", options: { color: "D5E1EC", breakLine: true } },
  { text: "list_tools          → 5 tools", options: { color: "D5E1EC", breakLine: true } },
  { text: "call kb_search      → 2 条规程命中", options: { color: "D5E1EC", breakLine: true } },
  { text: "call query_devices  → 10 台设备", options: { color: "D5E1EC" } },
], { x: 7.4, y: 2.4, w: 5.1, h: 1.9, fontSize: 12.5, fontFace: "Consolas",
  paraSpaceAfter: 6, margin: 0 });
s.addText([
  { text: "基于官方 mcp SDK（FastMCP）实现，非自造协议", options: { bullet: bu(), breakLine: true } },
  { text: "Cherry Studio / Cline / 任意标准客户端可直接配置接入", options: { bullet: bu(), breakLine: true } },
  { text: "REST 兼容层保留，轻量客户端与 CI 同样可用", options: { bullet: bu() } },
], { x: 7.4, y: 4.55, w: 5.1, h: 1.5, fontSize: 12.5, color: "C9D6E2", fontFace: F,
  paraSpaceAfter: 8, margin: 0 });

/* ---------- S9 工程质量 ---------- */
s = pres.addSlide();
pageBase(s, "工程质量：数据说话", "完整测试报告见 docs/22，全部可复现", 9);
const stats = [["55", "AI 服务单测"], ["9", "后端单测"], ["5", "套回归脚本"], ["0", "个问题"]];
stats.forEach((t, i) => {
  bigStat(s, M + i * 3.15, 1.75, 2.8, t[0], t[1], i === 3 ? ACCENT : PRIMARY);
});
s.addShape(pres.shapes.LINE, { x: M, y: 3.4, w: W - 2 * M, h: 0, line: { color: LINE, width: 1 } });
const quals = [
  ["统一鉴权与角色权限", "全业务接口 Token 认证（浏览器 + AI 服务双通道）；删设备/验收工单仅管理员——未登录 401、越权 403 有专项断言"],
  ["并发正确性", "单据编号并发唯一、多请求编排隔离均有专项回归测试（源于真实踩坑：15 并发上报 7~8 个 500 的问题已修复并留测试）"],
  ["可观测与审计", "每步工具调用记录真实耗时，任务总耗时入响应；判定留取证图，回答引规程出处"],
  ["降级可用", "无大模型密钥时全流程可跑（规则编排模式），演示永不失败；YOLO/OCR/大模型多级降级链"],
];
quals.forEach((q, i) => {
  const x = M + (i % 2) * 6.2, y = 3.66 + Math.floor(i / 2) * 1.5;
  s.addText(q[0], { x, y, w: 5.9, h: 0.36, fontSize: 15, bold: true, color: PRIMARY, fontFace: F, margin: 0 });
  s.addText(q[1], { x, y: y + 0.4, w: 5.9, h: 0.95, fontSize: 12, color: MUTED, fontFace: F, margin: 0 });
});

/* ---------- S10 码道开发 ---------- */
s = pres.addSlide();
pageBase(s, "码道（CodeArts）AI 原生开发全过程", "规范驱动 + Codebase 索引 + 生成即留痕", 10);
const phases = [
  ["需求", "Spec 驱动：需求描述 → 码道生成需求/规范文档，团队评审定稿"],
  ["编码", "Codebase 索引工程上下文，逐模块生成前后端与 AI 服务代码；报错回贴闭环修复"],
  ["测试", "码道生成 53+9 个单测；代码检查问题清零；流水线一键构建（.codearts/pipeline.yaml）"],
  ["部署", "码道辅助生成 Dockerfile / compose / ECS 部署脚本，华为云一键部署"],
];
phases.forEach((p, i) => {
  const x = M + i * 3.12;
  s.addShape(pres.shapes.OVAL, { x, y: 1.72, w: 0.62, h: 0.62, fill: { color: PRIMARY } });
  s.addText(String(i + 1), { x, y: 1.72, w: 0.62, h: 0.62, fontSize: 20, bold: true,
    color: "FFFFFF", fontFace: F, align: "center", valign: "middle", margin: 0 });
  if (i < 3) s.addShape(pres.shapes.LINE, { x: x + 0.72, y: 2.03, w: 2.3, h: 0,
    line: { color: PRI2, width: 1.5, endArrowType: "triangle" } });
  s.addText(p[0], { x, y: 2.5, w: 2.8, h: 0.38, fontSize: 17, bold: true, color: TEXT, fontFace: F, margin: 0 });
  s.addText(p[1], { x, y: 2.92, w: 2.78, h: 1.5, fontSize: 12, color: MUTED, fontFace: F, margin: 0 });
});
s.addShape(pres.shapes.ROUNDED_RECTANGLE, { x: M, y: 4.7, w: W - 2 * M, h: 1.75,
  fill: { color: TINT }, rectRadius: 0.06 });
s.addText([
  { text: "留痕即评分：", options: { bold: true, color: TEXT } },
  { text: "需求/编码/单测/部署四个阶段的码道会话截图、代码检查结果、流水线构建记录、部署录屏，统一归档于 docs/codearts-evidence/，登记表与核对清单见 docs/04。", options: { color: MUTED } },
], { x: M + 0.3, y: 4.95, w: W - 2 * M - 0.6, h: 0.75, fontSize: 13.5, fontFace: F, margin: 0 });
s.addText("关键阶段另附录屏（3–8 分钟完整过程），证据均来自团队自己的码道账号。", {
  x: M + 0.3, y: 5.75, w: W - 2 * M - 0.6, h: 0.4, fontSize: 12, color: MUTED, fontFace: F, margin: 0 });

/* ---------- S11 真实性 ---------- */
s = pres.addSlide();
pageBase(s, "真实性与落地", "真实场景 · 真实数据 · 真实部署", 11);
const reals = [
  ["真场景", ["南京工程学院真实校园配电房", "图书馆/教学楼配电房台账脱敏建模", "后勤运维部门为明确使用方"]],
  ["真数据", ["9 份规程语料（参照行业通行要求改编）", "30 天动态演示数据，编号日期自洽", "演示图集本地托管，YOLO 与大模型同源"]],
  ["真部署", ["华为云 ECS 公网可访问 + 测试账号", "docker compose 一键复现", "华为云 OCR 真实签名实现（AK/SK 即插即用）"]],
];
reals.forEach((r, i) => {
  const x = M + i * 4.18;
  s.addShape(pres.shapes.ROUNDED_RECTANGLE, { x, y: 1.7, w: 3.9, h: 4.3,
    fill: { color: i === 2 ? TINT : "FFFFFF" }, rectRadius: 0.05,
    line: { color: LINE, width: 1 } });
  s.addText(r[0], { x: x + 0.28, y: 1.95, w: 3.3, h: 0.45, fontSize: 19, bold: true,
    color: PRIMARY, fontFace: F, margin: 0 });
  s.addText(r[1].map((t, j) => ({ text: t, options: { bullet: bu(), breakLine: j < r[1].length - 1 } })),
    { x: x + 0.28, y: 2.55, w: 3.4, h: 3.2, fontSize: 12.5, color: MUTED, fontFace: F,
      paraSpaceAfter: 10, margin: 0, valign: "top" });
});
s.addText("如实声明：合成训练数据用于检测能力建设，真实照片识别由多模态大模型通道兜底——两层能力边界在代码与文档中均可核查。", {
  x: M, y: 6.25, w: W - 2 * M, h: 0.5, fontSize: 12, color: MUTED, fontFace: F, margin: 0 });

/* ---------- S12 演示路径 ---------- */
s = pres.addSlide();
pageBase(s, "现场演示路径（60 秒黄金路径）", "全程零打字，示例指令点击即发", 12);
const demo = [
  ["0-5s", "登录页「一键演示进入」", "角色体系一眼可见"],
  ["5-15s", "数据大屏扫过", "8 项 KPI + 实时动态流"],
  ["15-30s", "工作台点「识别照片」示例", "答案逐 token 流出 + 取证图 + 自动开单"],
  ["30-40s", "「分析红外测温图」示例", "热点定位 + 规程判据分级"],
  ["40-52s", "「巡检全部设备」", "自主任务链跑完，生成值班报告"],
  ["52-60s", "「刚才巡检结果怎么样？」", "会话记忆秒答；MCP 客户端双窗口收尾"],
];
demo.forEach((d, i) => {
  const y = 1.66 + i * 0.78;
  s.addText(d[0], { x: M, y, w: 1.1, h: 0.6, fontSize: 13, bold: true, color: ACCENT,
    fontFace: "Consolas", margin: 0, valign: "middle" });
  s.addText(d[1], { x: M + 1.25, y, w: 4.4, h: 0.6, fontSize: 14.5, bold: true, color: TEXT,
    fontFace: F, margin: 0, valign: "middle" });
  s.addText(d[2], { x: M + 5.8, y, w: 5.2, h: 0.6, fontSize: 12.5, color: MUTED,
    fontFace: F, margin: 0, valign: "middle" });
  if (i < 5) s.addShape(pres.shapes.LINE, { x: M + 1.25, y: y + 0.68, w: 9.9, h: 0,
    line: { color: LINE, width: 1 } });
});
s.addText("容灾预案：规则模式离线可跑；YOLO/大模型/OCR 三级降级链；演示图全部本地托管。", {
  x: M, y: 6.5, w: W - 2 * M, h: 0.36, fontSize: 12, color: MUTED, fontFace: F, margin: 0 });

/* ---------- S13 评分对照 ---------- */
s = pres.addSlide();
pageBase(s, "与评分标准逐项对应", "每一条都有代码、数据或可复现实验支撑", 13);
const dims = [
  ["作品完整性 50", ["四模块业务闭环 + 四服务组件全部可运行、可复现", "码道全流程开发留痕（截图/录屏/流水线）", "55+9 单测与 5 套回归脚本，测试报告成文"]],
  ["应用创新性 25", ["LLM 自主任务循环（真 ReAct）+ token 级流式", "三通道视觉体系 + 自研模型真实训练（mAP50 0.995）", "标准 MCP 服务端 + 会话记忆 + 语音输入 + 一次接线图"]],
  ["应用真实性 25", ["真实校园配电房场景与使用方", "真实台账/规程语料/演示照片，训练指标可复核", "华为云公网部署 + 华为云 OCR 签名级集成"]],
];
dims.forEach((d, i) => {
  const y = 1.66 + i * 1.66;
  s.addShape(pres.shapes.ROUNDED_RECTANGLE, { x: M, y, w: 2.6, h: 1.4,
    fill: { color: i === 1 ? TINT : "FFFFFF" }, rectRadius: 0.05, line: { color: LINE, width: 1 } });
  s.addText(d[0], { x: M + 0.2, y: y + 0.12, w: 2.2, h: 1.15, fontSize: 17, bold: true,
    color: PRIMARY, fontFace: F, margin: 0, valign: "middle" });
  s.addText(d[1].map((t, j) => ({ text: t, options: { bullet: bu(), breakLine: j < d[1].length - 1 } })),
    { x: M + 2.9, y: y + 0.1, w: 9.2, h: 1.3, fontSize: 13, color: TEXT, fontFace: F,
      paraSpaceAfter: 6, margin: 0, valign: "middle" });
});

/* ---------- S14 结尾 ---------- */
s = pres.addSlide();
s.background = { color: INK };
s.addText("让每一次巡检，都有 AI 陪同值班。", { x: M, y: 2.5, w: W - 2 * M, h: 0.9,
  fontSize: 40, bold: true, color: "FFFFFF", fontFace: F, margin: 0 });
s.addText("智巡电务 · 校园配电房智能运维 Agent", { x: M, y: 3.6, w: W - 2 * M, h: 0.5,
  fontSize: 18, color: ACCENT, fontFace: F, margin: 0 });
s.addShape(pres.shapes.LINE, { x: M, y: 4.6, w: 6.6, h: 0, line: { color: "2A3F55", width: 1 } });
s.addText("谢谢各位评委 · 欢迎现场体验演示环境", { x: M, y: 4.78, w: 8, h: 0.4,
  fontSize: 14, color: "B9C6D2", fontFace: F, margin: 0 });
s.addText("南京工程学院 · 2026 华为开发者大赛", { x: M, y: 6.85, w: 8, h: 0.34,
  fontSize: 12, color: "7E93A8", fontFace: F, margin: 0 });

pres.writeFile({ fileName: "../智巡电务-参赛PPT.pptx" }).then(() => console.log("PPT done"));
