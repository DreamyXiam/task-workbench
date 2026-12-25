import { createRouter,createWebHashHistory } from 'vue-router'
import { useAuth } from './stores/auth'
const FormCollections=()=>import('./views/FormCollections.vue')
const Dashboard=()=>import('./views/Dashboard.vue')
const Tasks=()=>import('./views/Tasks.vue')
const TaskBatch=()=>import('./views/TaskBatch.vue')
const TaskCreate=()=>import('./views/TaskCreate.vue')
const TaskDetail=()=>import('./views/TaskDetail.vue')
const Kpi=()=>import('./views/Kpi.vue')
const AuditLogs=()=>import('./views/AuditLogs.vue')
const Admin=()=>import('./views/Admin.vue')
const RolePermissions=()=>import('./views/RolePermissions.vue')
const Notifications=()=>import('./views/Notifications.vue')
const Reports=()=>import('./views/Reports.vue')
const Collaborations=()=>import('./views/Collaborations.vue')
const OrganizationChanges=()=>import('./views/OrganizationChanges.vue')
const CalendarSimulation=()=>import('./views/CalendarSimulation.vue')
export const router=createRouter({history:createWebHashHistory(),routes:[{path:'/collections',component:FormCollections,meta:{title:'部门填表'}},{path:'/collections/:id',component:FormCollections,meta:{title:'部门填表'}},{path:'/',component:Dashboard,meta:{title:'工作概览'}},{path:'/tasks',component:Tasks,meta:{title:'任务中心'}},{path:'/mine',component:Tasks,meta:{title:'我的任务'}},{path:'/tasks/new',component:TaskCreate,meta:{title:'布置任务'}},{path:'/tasks/import',component:TaskBatch,meta:{title:'批量布置任务'}},{path:'/tasks/:id',component:TaskDetail,meta:{title:'任务详情'}},{path:'/kpi',component:Kpi,meta:{title:'部门考核'}},{path:'/admin/permissions',component:RolePermissions,meta:{title:'角色权限配置'}},{path:'/admin/audit-logs',component:AuditLogs,meta:{title:'操作日志'}},{path:'/admin/:resource',component:Admin,meta:{title:'管理配置'}},{path:'/notifications',component:Notifications,meta:{title:'通知中心'}},{path:'/reports',component:Reports,meta:{title:'统计分析'}},{path:'/collaborations',component:Collaborations,meta:{title:'协同确认'}},{path:'/organization-changes',component:OrganizationChanges,meta:{title:'岗位与交接'}},{path:'/calendar-simulation',component:CalendarSimulation,meta:{title:'日历模拟'}},{path:'/:pathMatch(.*)*',redirect:'/'}]})
router.beforeEach(to=>{
  const auth=useAuth()
  const me=auth.me
  if(!me)return true
  const role=me.role
  const isLeader=['GROUP_LEADER','DIVISION_LEADER','COMPANY_LEADER'].includes(role)
  const isGlobalAdmin=role==='ADMIN'&&me.companyId==null
  const allows=(perm:string)=>!me.permissions||me.permissions.includes(perm)
  if((to.path==='/tasks/new'||to.path==='/tasks/import')&&(!isLeader&&!isGlobalAdmin||!allows('TASK_CREATE')))return '/tasks'
  if(to.path==='/admin/permissions'&&!isGlobalAdmin)return '/'
  if(to.path==='/admin/audit-logs'&&!(role==='ADMIN'||isLeader)||to.path==='/admin/audit-logs'&&!allows('AUDIT'))return '/'
  if(to.path.startsWith('/admin/')&&to.path!=='/admin/audit-logs'&&role!=='ADMIN')return '/'
  if((to.path==='/reports'||to.path==='/kpi'||to.path==='/calendar-simulation')&&role==='EMPLOYEE')return '/'
  return true
})
