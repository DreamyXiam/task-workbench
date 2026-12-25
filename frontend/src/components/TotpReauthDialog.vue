<script setup lang="ts">
import { ref, watch } from 'vue'
import { api, errorText } from '../api'
const props = defineProps<{ modelValue: boolean; hint?: string }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; verified: [] }>()
const code = ref(''), error = ref(''), busy = ref(false)
watch(() => props.modelValue, open => { if (open) { code.value = ''; error.value = '' } })
async function submit() {
  if (busy.value) return
  error.value = ''
  if (!/^\d{6}$/.test(code.value)) {
    error.value = '请输入六位动态验证码'
    return
  }
  busy.value = true
  try {
    await api.post('/auth/totp/verify', { code: code.value })
    code.value = ''
    emit('update:modelValue', false)
    emit('verified')
  } catch (e) {
    code.value = ''
    error.value = errorText(e)
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <el-dialog :model-value="modelValue" title="需要动态验证" width="440px" align-center class="app-card-dialog" :close-on-click-modal="false" @update:model-value="emit('update:modelValue', $event)">
    <p class="muted">{{ hint || '当前操作涉及敏感权限或导出，请输入验证器中的六位动态验证码后继续。' }}</p>
    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <el-form label-position="top" @submit.prevent="submit">
      <el-form-item label="六位动态验证码" required>
        <el-input v-model="code" maxlength="6" inputmode="numeric" autocomplete="one-time-code" placeholder="请输入 6 位数字" />
      </el-form-item>
      <div class="form-footer">
        <el-button :disabled="busy" @click="emit('update:modelValue', false)">取消</el-button>
        <el-button type="primary" native-type="submit" :loading="busy">验证并继续</el-button>
      </div>
    </el-form>
  </el-dialog>
</template>
