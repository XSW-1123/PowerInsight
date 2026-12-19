<script setup lang="ts">
import PageHeader from '../components/PageHeader.vue'

interface Stage { step: string; title: string; codearts: string; evidence: string; doc?: string }
const stages: Stage[] = [
  { step: '01', title: '需求分析', codearts: '研发知识问答 / 需求拆解', evidence: '痛点 → 功能拆解 → 评分维度对齐', doc: 'docs/01-需求分析.md' },
  { step: '02', title: '架构设计', codearts: '规范驱动开发 / 架构对话', evidence: '三端分离 + 多 Agent 编排 + 统一鉴权', doc: 'docs/03-技术架构.md' },
  { step: '03', title: '代码生成', codearts: '项目级代码生成 / Codebase 索引', evidence: '后端 / AI 服务 / 前端全栈代码', doc: 'docs/05-关键决策与最佳实践.md' },
  { step: '04', title: '单元测试生成', codearts: '单测用例生成', evidence: '后端 14 项 · AI 65 项（含预测模型/根因分析专项）', doc: 'docs/22-系统测试报告.md' },
  { step: '05', title: '回归验证', codearts: '端到端自检脚本', evidence: '5 套 CI 回归脚本，覆盖接口/AI/边界/并发/新功能', doc: '.ci/run_all.py' },
  { step: '06', title: '部署上线', codearts: '部署脚本 / 容器化', evidence: '华为云部署指南与一键启动', doc: 'docs/09-部署指南.md' }
]

const quality = [
  { label: '后端单元测试', value: '14 项通过' },
  { label: 'AI 单元测试', value: '65 项通过' },
  { label: '端到端回归', value: '5 套全绿' },
  { label: '前端类型检查', value: 'vue-tsc 通过' }
]

const capabilities = [
  { name: '多智能体协同', desc: 'Planner / 巡检 / 缺陷识别 / 诊断 / 工单 / 预测运维协同编排，协作链可视化' },
  { name: '标准 MCP 工具层', desc: '以 Model Context Protocol 暴露 5 个可复用工具，支持任意 MCP 客户端接入' },
  { name: '预测性维护', desc: '设备健康画像与劣化趋势预测，确定性可解释，支撑主动预防' },
  { name: 'RAG 混合检索', desc: 'BM25 + 向量 RRF 的电力规程知识库，回答可溯源' },
  { name: '能力自检', desc: '系统诊断页一屏核验华为能力与 AI 能力启用状态' },
  { name: '用户验证闭环', desc: '试点反馈/试用申请 + CSV 台账导入，真实数据来源可追溯' }
]
</script>

<template>
  <div class="page">
    <PageHeader title="码道 AI 原生研发" desc="本项目全程使用华为云码道（CodeArts）代码智能体开发——从需求分析到部署上线的完整留痕" />

    <section class="panel">
      <div class="panel__head">
        <div class="panel__title">AI 原生开发流水线</div>
        <span class="text-subtle" style="font-size:12px">每一步均有码道功能与证据材料支撑</span>
      </div>
      <div class="pipe">
        <div v-for="s in stages" :key="s.step" class="pipe__stage">
          <div class="pipe__num tnum">{{ s.step }}</div>
          <div class="pipe__title">{{ s.title }}</div>
          <div class="pipe__ca">{{ s.codearts }}</div>
          <div class="pipe__ev">{{ s.evidence }}</div>
          <div v-if="s.doc" class="pipe__doc mono">{{ s.doc }}</div>
        </div>
      </div>
    </section>

    <section class="panel">
      <div class="panel__head">
        <div class="panel__title">可量化质量佐证</div>
      </div>
      <div class="qgrid">
        <div v-for="q in quality" :key="q.label" class="qcard">
          <div class="qcard__value">{{ q.value }}</div>
          <div class="qcard__label">{{ q.label }}</div>
        </div>
      </div>
    </section>

    <section class="panel">
      <div class="panel__head">
        <div class="panel__title">本系统的 AI 原生能力（自举验证）</div>
        <span class="text-subtle" style="font-size:12px">用 AI 开发 AI——产品本身即是一套 Agent 应用</span>
      </div>
      <div class="capgrid">
        <div v-for="c in capabilities" :key="c.name" class="capcard">
          <div class="capcard__name">{{ c.name }}</div>
          <div class="capcard__desc">{{ c.desc }}</div>
        </div>
      </div>
    </section>
  </div>
</template>

<style scoped>
.pipe { display: grid; grid-template-columns: repeat(6, minmax(0, 1fr)); gap: 10px; }
.pipe__stage {
  border: 1px solid var(--border); border-radius: var(--radius);
  padding: 12px; background: var(--bg-subtle);
}
.pipe__num { font-size: 20px; font-weight: 700; color: var(--primary-700); }
.pipe__title { font-size: 13px; font-weight: 600; color: var(--text-strong); margin-top: 4px; }
.pipe__ca { font-size: 11px; color: var(--primary-700); margin-top: 4px; }
.pipe__ev { font-size: 12px; color: var(--text-muted); margin-top: 6px; line-height: 1.5; }
.pipe__doc { font-size: 10px; color: var(--text-subtle); margin-top: 6px; word-break: break-all; }

.qgrid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; }
.qcard { border: 1px solid var(--border); border-radius: var(--radius); padding: 14px; background: var(--bg-surface); text-align: center; }
.qcard__value { font-size: 18px; font-weight: 700; color: var(--text-strong); }
.qcard__label { font-size: 12px; color: var(--text-muted); margin-top: 4px; }

.capgrid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; }
.capcard { border: 1px solid var(--border); border-radius: var(--radius); padding: 12px 14px; background: var(--bg-subtle); }
.capcard__name { font-size: 13px; font-weight: 600; color: var(--text-strong); }
.capcard__desc { font-size: 12px; color: var(--text-muted); margin-top: 6px; line-height: 1.6; }

@media (max-width: 1100px) {
  .pipe { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .qgrid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .capgrid { grid-template-columns: 1fr; }
}
</style>