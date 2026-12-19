<script setup lang="ts">
import { computed } from 'vue'

/**
 * 配电房一次接线图（SVG 单线图）。
 * 领域真实感的签名组件：两段母线 + 母联 + 进线 + 设备图元
 * （变压器/开关柜/仪表/屏柜标准电气符号），健康度着色，未闭环缺陷角标。
 * 点击设备向上抛出 select 事件，由父级决定跳转（如携带指令去工作台巡检）。
 */
const props = withDefaults(defineProps<{
  devices: any[]
  /** deviceId → 未闭环缺陷数 */
  openDefects?: Record<number, number>
  /** dark 用于大屏，light 用于看板 */
  theme?: 'light' | 'dark'
}>(), {
  openDefects: () => ({}),
  theme: 'light'
})

const emit = defineEmits<{ (e: 'select', device: any): void }>()

const C = computed(() => props.theme === 'dark'
  ? {
      bus: '#9ba1a9', line: '#4a4f57', text: '#9ba1a9', sub: '#6b7078',
      ok: '#4ea578', good: '#8a94a6', warn: '#d99a3d', bad: '#d95f4e',
      symbol: '#c9cdd3', hover: 'rgba(208,138,69,0.10)'
    }
  : {
      bus: '#26292e', line: '#9aa0a8', text: '#5c636d', sub: '#9aa0a8',
      ok: '#2e7d4f', good: '#5c636d', warn: '#a86a12', bad: '#b03a2c',
      symbol: '#3c424b', hover: 'rgba(176,98,28,0.06)'
    })

function healthColor(score: number | null | undefined) {
  const v = Number(score ?? 0)
  if (v >= 90) return C.value.ok
  if (v >= 80) return C.value.good
  if (v >= 60) return C.value.warn
  return C.value.bad
}

/** 按配电房分组，段内按类型排序（变压器靠进线侧，符合真实柜序） */
const sections = computed(() => {
  const order: Record<string, number> = { TRANSFORMER: 0, SWITCHGEAR: 1, METER: 2, CABINET: 3 }
  const groups = new Map<string, any[]>()
  for (const d of props.devices) {
    const room = d.roomCode || '未分组'
    if (!groups.has(room)) groups.set(room, [])
    groups.get(room)!.push(d)
  }
  const rooms = [...groups.keys()].sort()
  return rooms.map((room, idx) => {
    const list = (groups.get(room) || [])
      .slice()
      .sort((a, b) => (order[a.deviceType] ?? 9) - (order[b.deviceType] ?? 9))
    // 每段 510px 宽；设备沿母线均匀布置
    const x0 = 16 + idx * 530
    const busX1 = x0 + 34
    const busX2 = x0 + 496
    const n = Math.max(list.length, 1)
    const step = Math.min(66, (busX2 - busX1 - 30) / Math.max(n - 1, 1))
    const firstX = busX1 + (busX2 - busX1 - step * (n - 1)) / 2
    return {
      room,
      list: list.map((d, i) => ({ ...d, dx: firstX + i * step })),
      inX: x0 + 34,
      busX1, busX2,
      feedLabel: idx === 0 ? '10kV 进线 1' : '10kV 进线 2'
    }
  })
})

/** 母联开关位于两段之间 */
const tie = computed(() => {
  if (sections.value.length < 2) return null
  const a = sections.value[0]
  return { x1: a.busX2, x2: a.busX2 + 34 }
})

/** 段内设备较多时名称截断，避免相邻标签重叠；完整名见悬浮提示。 */
function shortName(name: string) {
  const n = String(name || '')
  return n.length > 5 ? n.slice(0, 5) + '…' : n
}

const VIEW_W = 1064
const VIEW_H = 196
</script>

<template>
  <svg :viewBox="`0 0 ${VIEW_W} ${VIEW_H}`" class="old" preserveAspectRatio="xMidYMid meet">
    <defs>
      <marker id="old-dot" markerWidth="4" markerHeight="4" refX="2" refY="2">
        <circle cx="2" cy="2" r="1.6" :fill="C.bus" />
      </marker>
    </defs>

    <g v-for="sec in sections" :key="sec.room">
      <!-- 进线 -->
      <text :x="sec.inX + 4" y="14" :fill="C.sub" font-size="10">{{ sec.feedLabel }}</text>
      <line :x1="sec.inX" y1="18" :x2="sec.inX" y2="36" :stroke="C.line" stroke-width="1.5" />
      <!-- 进线断路器 -->
      <rect :x="sec.inX - 5" y="36" width="10" height="10" fill="none" :stroke="C.symbol" stroke-width="1.5" />
      <line :x1="sec.inX" y1="46" :x2="sec.inX" y2="62" :stroke="C.line" stroke-width="1.5" />
      <!-- 母线 -->
      <text :x="sec.busX1" y="80" :fill="C.sub" font-size="9" letter-spacing="1">{{ sec.room }} 段母线</text>
      <line :x1="sec.busX1" y1="62" :x2="sec.busX2" y2="62" :stroke="C.bus" stroke-width="3.5" stroke-linecap="round" />

      <!-- 设备间隔 -->
      <g v-for="d in sec.list" :key="d.id"
         class="bay" :transform="`translate(${d.dx}, 0)`"
         @click="emit('select', d)">
        <!-- 垂直引下线 -->
        <line x1="0" y1="62" x2="0" y2="82" :stroke="C.line" stroke-width="1.2" />
        <!-- 隔离开关（斜闸） -->
        <line x1="-5" y1="82" x2="5" y2="90" :stroke="C.symbol" stroke-width="1.4" />
        <line x1="0" y1="90" x2="0" y2="98" :stroke="C.line" stroke-width="1.2" />

        <!-- 设备图元 -->
        <g v-if="d.deviceType === 'TRANSFORMER'">
          <circle cx="0" cy="108" r="10" fill="none" :stroke="healthColor(d.healthScore)" stroke-width="1.8" />
          <circle cx="0" cy="124" r="10" fill="none" :stroke="healthColor(d.healthScore)" stroke-width="1.8" />
        </g>
        <g v-else-if="d.deviceType === 'SWITCHGEAR'">
          <rect x="-10" y="100" width="20" height="24" rx="1.5" fill="none" :stroke="healthColor(d.healthScore)" stroke-width="1.8" />
          <rect x="-3.5" y="106" width="7" height="7" fill="none" :stroke="healthColor(d.healthScore)" stroke-width="1.2" />
        </g>
        <g v-else-if="d.deviceType === 'METER'">
          <circle cx="0" cy="112" r="11" fill="none" :stroke="healthColor(d.healthScore)" stroke-width="1.8" />
          <text x="0" y="116" text-anchor="middle" :fill="healthColor(d.healthScore)" font-size="9" font-weight="600">M</text>
        </g>
        <g v-else>
          <rect x="-9" y="99" width="18" height="27" rx="1.5" fill="none" :stroke="healthColor(d.healthScore)" stroke-width="1.8" />
          <line x1="-4" y1="106" x2="4" y2="106" :stroke="healthColor(d.healthScore)" stroke-width="1.2" />
          <line x1="-4" y1="111" x2="4" y2="111" :stroke="healthColor(d.healthScore)" stroke-width="1.2" />
        </g>

        <!-- 未闭环缺陷角标 -->
        <g v-if="(openDefects[d.id] || 0) > 0">
          <path d="M 12 98 l 6 10 h -12 z" :fill="C.bad" />
          <text x="15" y="107" text-anchor="middle" fill="#fff" font-size="8" font-weight="700">!</text>
        </g>

        <!-- 名称与状态：名称截断防重叠，完整信息在悬浮提示 -->
        <title>{{ d.deviceName }}（{{ d.deviceCode }}）健康度 {{ d.healthScore }}</title>
        <text x="0" y="150" text-anchor="middle" :fill="C.text" font-size="10.5">{{ shortName(d.deviceName) }}</text>
        <text x="0" y="165" text-anchor="middle" :fill="healthColor(d.healthScore)" font-size="11" font-weight="600" class="tnum">
          {{ d.healthScore }}
        </text>
        <!-- 点击热区 -->
        <rect x="-26" y="72" width="52" height="100" fill="transparent" class="bay-hit" />
      </g>
    </g>

    <!-- 母联 -->
    <g v-if="tie">
      <line :x1="tie.x1" y1="62" :x2="tie.x2" y2="62" :stroke="C.line" stroke-width="1.5" />
      <rect :x="tie.x1 + 12" y="57" width="10" height="10" fill="none" :stroke="C.symbol" stroke-width="1.5" />
      <text :x="tie.x1 + 17" y="48" text-anchor="middle" :fill="C.sub" font-size="9">母联</text>
    </g>
  </svg>
</template>

<style scoped>
.old { width: 100%; height: 100%; display: block; }
.bay { cursor: pointer; }
.bay:hover .bay-hit { fill: v-bind('C.hover'); }
.bay text { user-select: none; }
</style>
