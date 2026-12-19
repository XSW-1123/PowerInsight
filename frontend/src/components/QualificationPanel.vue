<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { qualificationApi, userApi, type QualificationItem } from '../api'
import { hasRole } from '../utils/auth'

const TYPE_LABEL: Record<string, string> = {
  HIGH_VOLTAGE: '高压电工作业', TICKET_ISSUER: '工作票签发人', TICKET_PERMITTER: '工作许可人',
  OPERATOR: '倒闸操作人', GUARDIAN: '操作监护人', WORK_LEADER: '工作负责人'
}
const mine = ref<QualificationItem[]>([])
const all = ref<QualificationItem[]>([])
const users = ref<any[]>([])
const dialogVisible = ref(false)
const saving = ref(false)
const form = reactive({
  userId: undefined as number | undefined,
  qualificationType: 'HIGH_VOLTAGE',
  certificateNo: '',
  issuingAuthority: '',
  validFrom: '',
  validUntil: '',
  remark: ''
})

function userName(id: number) {
  return users.value.find(u => u.id === id)?.realName || `用户#${id}`
}

async function load() {
  mine.value = await qualificationApi.my()
  if (hasRole('ADMIN')) {
    const [rows, people] = await Promise.all([qualificationApi.page(), userApi.list()])
    all.value = rows
    users.value = people
  }
}

async function create() {
  if (!form.userId || !form.certificateNo.trim() || !form.issuingAuthority.trim() || !form.validUntil) {
    ElMessage.warning('请完整填写人员、证书编号、发证/批准机构与有效期')
    return
  }
  saving.value = true
  try {
    await qualificationApi.create({ ...form })
    ElMessage.success('已登记为待核验资质，请完成线下官方核验后再确认')
    dialogVisible.value = false
    Object.assign(form, { certificateNo: '', issuingAuthority: '', validFrom: '', validUntil: '', remark: '' })
    await load()
  } finally {
    saving.value = false
  }
}

async function verify(row: QualificationItem) {
  await ElMessageBox.confirm(
    `确认已通过应急管理部证书平台或本单位批准名单核验 ${userName(row.userId)} 的「${TYPE_LABEL[row.qualificationType]}」资格？`,
    '线下核验确认', { type: 'warning' }
  )
  await qualificationApi.verify(row.id)
  ElMessage.success('已记录核验状态与核验时间')
  await load()
}

async function revoke(row: QualificationItem) {
  await ElMessageBox.confirm('撤销后该资质立即不能用于业务准入，是否继续？', '撤销资质', { type: 'warning' })
  await qualificationApi.revoke(row.id)
  ElMessage.success('资质已撤销')
  await load()
}

onMounted(load)
</script>

<template>
  <section class="panel qualification-panel">
    <div class="panel__head">
      <div>
        <div class="panel__title">人员作业资质</div>
        <div class="qualification-note">系统角色 ≠ 作业资格。生产仅接受 VERIFIED 有效资质，DEMO 记录禁止用于真实现场。</div>
      </div>
      <el-button v-if="hasRole('ADMIN')" size="small" @click="dialogVisible = true">登记资质</el-button>
    </div>
    <el-table :data="hasRole('ADMIN') ? all : mine" size="small" max-height="310">
      <el-table-column v-if="hasRole('ADMIN')" label="人员" width="100">
        <template #default="{ row }">{{ userName(row.userId) }}</template>
      </el-table-column>
      <el-table-column label="资格类型" min-width="130">
        <template #default="{ row }">{{ TYPE_LABEL[row.qualificationType] || row.qualificationType }}</template>
      </el-table-column>
      <el-table-column prop="issuingAuthority" label="发证/批准机构" min-width="160" show-overflow-tooltip />
      <el-table-column prop="validUntil" label="有效期至" width="110" />
      <el-table-column label="状态" width="120">
        <template #default="{ row }">
          <el-tag size="small" :type="row.status === 'REVOKED' ? 'danger' : row.verificationStatus === 'VERIFIED' ? 'success' : 'warning'">
            {{ row.status === 'REVOKED' ? '已撤销' : row.verificationStatus === 'VERIFIED' ? '已核验' : row.verificationStatus === 'DEMO' ? '演示资质' : '待核验' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column v-if="hasRole('ADMIN')" label="操作" width="145" fixed="right">
        <template #default="{ row }">
          <el-button v-if="row.verificationStatus === 'PENDING' && row.status === 'ACTIVE'" link type="primary" @click="verify(row)">确认核验</el-button>
          <el-button v-if="row.status === 'ACTIVE'" link type="danger" @click="revoke(row)">撤销</el-button>
        </template>
      </el-table-column>
      <template #empty><div class="empty-note">暂无资质记录，不能办理需要资质的现场作业</div></template>
    </el-table>

    <el-dialog v-model="dialogVisible" title="登记人员资质（先登记，后线下核验）" width="560px">
      <el-form label-width="110px">
        <el-form-item label="人员" required>
          <el-select v-model="form.userId" filterable style="width:100%">
            <el-option v-for="u in users" :key="u.id" :label="`${u.realName}（${u.username}）`" :value="u.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="资格类型" required>
          <el-select v-model="form.qualificationType" style="width:100%">
            <el-option v-for="(label, key) in TYPE_LABEL" :key="key" :label="label" :value="key" />
          </el-select>
        </el-form-item>
        <el-form-item label="证书/批准编号" required><el-input v-model="form.certificateNo" /></el-form-item>
        <el-form-item label="发证/批准机构" required><el-input v-model="form.issuingAuthority" /></el-form-item>
        <el-form-item label="有效期" required>
          <el-date-picker v-model="form.validFrom" type="date" value-format="YYYY-MM-DD" placeholder="开始日期" style="width:48%" />
          <el-date-picker v-model="form.validUntil" type="date" value-format="YYYY-MM-DD" placeholder="结束日期" style="width:48%;margin-left:4%" />
        </el-form-item>
        <el-form-item label="备注"><el-input v-model="form.remark" placeholder="核验材料或批准文件说明" /></el-form-item>
      </el-form>
      <el-alert type="info" :closable="false" title="登记后状态为待核验。请先在 http://cx.mem.gov.cn/ 或单位批准名单中核对，再点击“确认核验”。" />
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="create">保存待核验记录</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<style scoped>
.qualification-panel { margin-top:16px; }
.qualification-note { margin-top:4px; color:var(--text-subtle); font-size:11px; }
</style>
