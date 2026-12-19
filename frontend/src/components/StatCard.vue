<script setup lang="ts">
defineProps<{
  label: string
  value: string | number
  unit?: string
  tone?: 'default' | 'success' | 'warning' | 'danger'
}>()
</script>

<template>
  <div class="stat-card">
    <div class="stat-label">{{ label }}</div>
    <div class="stat-value" :class="tone && tone !== 'default' ? `tone-${tone}` : ''">
      {{ value }}<span v-if="unit" class="stat-unit">{{ unit }}</span>
    </div>
  </div>
</template>