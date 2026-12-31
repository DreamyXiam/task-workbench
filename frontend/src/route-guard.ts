import type { Me } from './domain'

export function guardRoute(path:string,me:Me|null):string|true{
  if(!me)return true
  const role=me.role
  const isLeader=['GROUP_LEADER','DIVISION_LEADER','COMPANY_LEADER'].includes(role)
  const isGlobalAdmin=role==='ADMIN'&&me.companyId==null
  const allows=(perm:string)=>!me.permissions||me.permissions.includes(perm)
  if(me.delegation){
    const allowedPrefixes=['/tasks','/mine','/organization-changes']
    if(!allowedPrefixes.some(p=>path===p||path.startsWith('/tasks/'))||path==='/tasks/new'||path==='/tasks/import')return '/tasks'
    return true
  }
  if((path==='/tasks/new'||path==='/tasks/import')&&(!isLeader&&!isGlobalAdmin||!allows('TASK_CREATE')))return '/tasks'
  if(path==='/admin/permissions'&&!isGlobalAdmin)return '/'
  if(path==='/admin/audit-logs'&&(!(role==='ADMIN'||isLeader)||!allows('AUDIT')))return '/'
  if(path.startsWith('/admin/')&&path!=='/admin/audit-logs'){
    if(role!=='ADMIN')return '/'
    const res=path.slice('/admin/'.length)
    const permMap:Record<string,string>={companies:'ORG_ADMIN',departments:'ORG_ADMIN',users:'USER_ADMIN',tags:'RULE_ADMIN',rules:'RULE_ADMIN','notification-channels':'CHANNEL_ADMIN'}
    if(permMap[res]&&!allows(permMap[res]))return '/'
  }
  if(path==='/reports'&&(role==='EMPLOYEE'||role==='ADMIN'&&!isGlobalAdmin||!allows('REPORTS')))return '/'
  if((path==='/kpi'||path==='/calendar-simulation')&&(role==='EMPLOYEE'||!allows('KPI')))return '/'
  if(path==='/collaborations'&&!allows('COLLABORATION'))return '/'
  if(path==='/notifications'&&!allows('NOTIFICATIONS'))return '/'
  if(path==='/organization-changes'&&(!allows('ORGANIZATION')||role==='ADMIN'&&!allows('USER_ADMIN')))return '/'
  if((path==='/tasks'||path==='/mine'||path.startsWith('/tasks/')||path.startsWith('/collections'))&&!allows('TASK_VIEW'))return '/'
  return true
}
