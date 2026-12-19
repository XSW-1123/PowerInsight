<template>
  <div class="nf">
    <div class="nf__code">404</div>
    <div class="nf__title">页面不存在</div>
    <div class="nf__desc">你访问的页面可能已被移除，或地址有误</div>
    <el-button type="primary" @click="$router.push('/chat')">返回工作台</el-button>
  </div>
</template>

<style scoped>
.nf {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  padding: 80px 20px;
}
.nf__code { font-size: 44px; font-weight: 600; color: var(--text-subtle); letter-spacing: 2px; }
.nf__title { font-size: 16px; font-weight: 600; color: var(--text-strong); }
.nf__desc { font-size: 13px; color: var(--text-muted); margin-bottom: 10px; }
</style>