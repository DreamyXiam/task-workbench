<script setup lang="ts">
import { onMounted,ref } from 'vue'
import { ElMessage } from 'element-plus'
import { api,errorText } from '../api'
import { date,listItems } from '../domain'
import type { Row,Page } from '../domain'
import { useLoad,usePoll } from '../composables'
import PageState from '../components/PageState.vue'
const {loading,error,run}=useLoad(),items=ref<Row[]>([]),page=ref(1),total=ref(0),filter=ref(''),operationError=ref(''),busy=ref(false),readingId=ref<string|number|null>(null)
function notifyChange(){window.dispatchEvent(new CustomEvent('notifications-changed'))}
function load(silent=false){run(()=>api.get<Page>('/notifications',{page:page.value,pageSize:20,read:filter.value||undefined}),v=>{items.value=listItems(v);total.value=v.total??items.value.length},{silent})}
async function read(n:Row){if(busy.value||readingId.value!=null)return;readingId.value=n.id;operationError.value='';try{await api.post(`/notifications/${n.id}/read`);notifyChange();load()}catch(e){operationError.value=errorText(e)}finally{readingId.value=null}}
function openTask(n:Row){if(!n.readAt&&!n.isRead){api.post(`/notifications/${n.id}/read`).then(()=>notifyChange()).catch(()=>{/* ignore */})}}
async function readAll(){if(busy.value)return;busy.value=true;operationError.value='';try{await api.post('/notifications/read-all');ElMessage.success('已全部标为已读');notifyChange();load()}catch(e){operationError.value=errorText(e)}finally{busy.value=false}}
async function archive(){if(busy.value)return;busy.value=true;operationError.value='';try{await api.post('/notifications/archive');page.value=1;notifyChange();load()}catch(e){operationError.value=errorText(e)}finally{busy.value=false}}
onMounted(()=>load());usePoll(()=>{if(!loading.value)load(true)})
</script>
<template><section class="page-heading"><div><p class="eyebrow">NOTIFICATION CENTER</p><h1>通知中心</h1><p class="muted">任务变更、协同申请与重要节点提醒。</p></div><div class="action-strip"><el-button :loading="busy" @click="readAll">全部标为已读</el-button><el-button :loading="busy" @click="archive">归档已读通知</el-button></div></section><el-alert v-if="operationError" :title="operationError" type="error" :closable="false"/><section class="panel"><div class="status-tabs"><button :class="{selected:filter===''}" @click="filter='';page=1;load()">全部通知</button><button :class="{selected:filter==='false'}" @click="filter='false';page=1;load()">未读</button><button :class="{selected:filter==='true'}" @click="filter='true';page=1;load()">已读</button></div><PageState :loading="loading" :error="error" :empty="!items.length" @retry="load()"><article v-for="n in items" :key="n.id" class="notification-item" :class="{unread:!n.readAt&&!n.isRead}"><div class="notification-mark">{{ n.readAt||n.isRead?'知':'新' }}</div><div class="notification-body"><h3>{{ n.title||'工作通知' }}</h3><p class="pre-wrap">{{ n.content||n.message }}</p><small>{{ date(n.createdAt) }}</small><router-link v-if="n.taskId" :to="'/tasks/'+n.taskId" class="text-link" @click="openTask(n)">查看任务 →</router-link></div><el-button v-if="!n.readAt&&!n.isRead" text :loading="readingId===n.id" :disabled="busy||readingId!=null" @click="read(n)">标为已读</el-button></article></PageState><div class="pagination"><el-pagination v-model:current-page="page" :total="total" :page-size="20" layout="prev,pager,next" @current-change="load()"/></div></section></template>
