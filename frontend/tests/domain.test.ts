import { describe, expect, it, beforeEach } from 'vitest'
import { allowed, validateAssignment, kpiDisplayScore, canReadKpiScores, reworkDepartmentOptions, overdue, statuses, date } from '../src/domain'
import { ApiError, api, randomUuid, transport, resetSessionBoundary, sessionEpoch, onSessionExpired } from '../src/api'
import { guardRoute } from '../src/route-guard'
import { lastDataUpdatedAt,markDataUpdated } from '../src/data-refresh'
import { createPinia, setActivePinia } from 'pinia'
import { useAuth } from '../src/stores/auth'
const envelope = (data: unknown) => ({ data: { code:'OK', data, message:'', traceId:'t1' }, status:200, statusText:'OK', headers:{}, config: {} as any })
beforeEach(() => { setActivePinia(createPinia()); resetSessionBoundary() })
describe('authorization display policy', () => {
  it('uses the submission or summary time for overdue badges and preserves historical lateness', () => {
    const deadline='2020-01-10T00:00:00Z',onTime='2020-01-09T00:00:00Z',late='2020-01-11T00:00:00Z'
    expect(overdue({status:'SUBMITTED',deadline,submittedAt:onTime})).toBe(false)
    expect(overdue({status:'SUBMITTED',deadline,submittedAt:late})).toBe(true)
    expect(overdue({status:'PENDING_ACCEPTANCE',deadline,summarizedAt:onTime})).toBe(false)
    expect(overdue({status:'IN_PROGRESS',deadline})).toBe(true)
    expect(overdue({status:'ACCEPTED',deadline,everOverdue:true})).toBe(true)
  })
  it('does not infer permission from a role or a missing action list', () => { expect(allowed({role:'ADMIN'}, 'accept')).toBe(false); expect(allowed({allowedActions:['accept']},'cancel')).toBe(false); expect(allowed({allowedActions:['accept']},'accept')).toBe(true) })
  it('requires one host and distinct collaborators excluding host without a fixed count limit', () => { expect(validateAssignment('',[])).toBeTruthy(); expect(validateAssignment('a',['b','c','d'])).toBe(''); expect(validateAssignment('a',['a'])).toBeTruthy(); expect(validateAssignment('a',['b','b'])).toBeTruthy(); expect(validateAssignment('a',['b','c'])).toBe('') })
})
describe('session boundary and transport', () => {
  it('shows the time of successful business data and clears it when the session changes', async () => {
    transport.defaults.adapter=config=>Promise.resolve({...envelope({items:[]}),config})
    expect(lastDataUpdatedAt.value).toBeNull()
    await api.get('/tasks')
    expect(lastDataUpdatedAt.value).toBeNull()
    markDataUpdated()
    const updated=lastDataUpdatedAt.value
    expect(updated).toBeTypeOf('number')
    transport.defaults.adapter=config=>Promise.resolve({...config,status:403,data:{code:'FORBIDDEN',message:'无权访问'}} as any)
    await expect(api.get('/tasks')).rejects.toMatchObject({status:403})
    expect(lastDataUpdatedAt.value).toBe(updated)
    resetSessionBoundary()
    expect(lastDataUpdatedAt.value).toBeNull()
  })
  it('does not let an old CSRF request clear the new session request', async () => {
    const pending: Array<(value:any)=>void> = []
    let csrfCalls = 0
    transport.defaults.adapter = config => {
      if (config.url === '/auth/csrf') {
        csrfCalls++
        return new Promise(resolve => pending.push(value => resolve({...value, config})))
      }
      return Promise.resolve({...envelope({}), config})
    }
    const old = api.post('/tasks',{}).catch(error => error)
    await Promise.resolve()
    resetSessionBoundary()
    const current = api.post('/tasks',{})
    await Promise.resolve()
    pending[0](envelope({token:'old',headerName:'X-CSRF-TOKEN'}))
    expect((await old).code).toBe('STALE_SESSION')
    const concurrent = api.post('/tasks',{})
    await Promise.resolve()
    expect(csrfCalls).toBe(2)
    pending[1](envelope({token:'current',headerName:'X-CSRF-TOKEN'}))
    await Promise.all([current,concurrent])
  })
  it('rejects an old request after changing context', async () => { let finish!: (v:any)=>void; transport.defaults.adapter = () => new Promise(r=>{finish=r}); const p=api.get('/tasks'); await Promise.resolve(); resetSessionBoundary(); finish(envelope({items:[{id:'old'}]})); await expect(p).rejects.toMatchObject({code:'STALE_SESSION'}) })
  it('sends cookies, CSRF and a fresh idempotency key for business writes', async () => { const seen:any[]=[]; transport.defaults.adapter=async config=>{ seen.push(config); return {...envelope(config.url==='/auth/csrf'?{token:'token',headerName:'X-CSRF-TOKEN'}:{}),config} }; await api.post('/tasks',{title:'a'}); await api.post('/tasks',{title:'b'}); const writes=seen.filter(x=>x.url==='/tasks'); expect(writes[0].withCredentials).toBe(true); expect(writes[0].headers.get('X-CSRF-TOKEN')).toBe('token'); expect(writes[0].headers.get('Idempotency-Key')).toBeTruthy(); expect(writes[0].headers.get('Idempotency-Key')).not.toBe(writes[1].headers.get('Idempotency-Key')) })
  it('preserves error trace and conflict semantics', async () => { transport.defaults.adapter=async config=>config.url==='/auth/csrf'?{...envelope({token:'t',headerName:'X-CSRF-TOKEN'}),config}:({...envelope(null),config,status:409,data:{code:'VERSION_CONFLICT',message:'请刷新',traceId:'conflict-1'}}); await expect(api.post('/auth/login',{})).rejects.toMatchObject({status:409,traceId:'conflict-1'}) })
  it('clears identity on expiration and advances session boundary', () => { const auth=useAuth(); auth.me={id:'u1',name:'姓名',role:'EMPLOYEE',accountSuffix:'0001',companyId:'c1',deptId:'d1',scopes:[]}; const epoch=sessionEpoch(); auth.clear(); expect(auth.me).toBeNull(); expect(sessionEpoch()).toBeGreaterThan(epoch) })
  it('keeps login closed during forced password or TOTP steps', () => { const auth=useAuth(); auth.me={id:'u',name:'名',role:'ADMIN',accountSuffix:'01',companyId:'c',deptId:'d',scopes:[],mustChangePassword:true,totpRequired:true,totpVerified:false}; expect(auth.ready).toBe(false); auth.me.mustChangePassword=false; expect(auth.ready).toBe(false); auth.me.totpVerified=true; expect(auth.ready).toBe(true) })
  it('expires the active store when the server returns 401', async () => { const auth=useAuth(); onSessionExpired(()=>auth.clear());auth.me={id:'u',name:'名',role:'EMPLOYEE',accountSuffix:'01',companyId:'c',scopes:[]};transport.defaults.adapter=async config=>({...envelope(null),config,status:401,data:{code:'UNAUTHENTICATED',message:'会话已过期',traceId:'expired-1'}});await expect(api.get('/tasks')).rejects.toMatchObject({status:401,traceId:'expired-1'});expect(auth.me).toBeNull() })
  it('ignores an old 401 without clearing a newly established context', async () => {const auth=useAuth();onSessionExpired(()=>auth.clear());let finish!: (v:any)=>void;transport.defaults.adapter=()=>new Promise(r=>{finish=r});const p=api.get('/tasks');await Promise.resolve();resetSessionBoundary();auth.me={id:'new',name:'新岗位',role:'EMPLOYEE',accountSuffix:'01',companyId:'b',scopes:[]};finish({...envelope(null),status:401,data:{code:'UNAUTHENTICATED',message:'旧会话'}});await expect(p).rejects.toMatchObject({code:'STALE_SESSION'});expect(auth.me?.id).toBe('new')})
  it('formats structured errors without exposing stack objects', () => { expect(new ApiError(403,'FORBIDDEN','无权限','a').message).toContain('无权限') })
})

describe('real KPI and cross-company action contracts',()=>{
 it('displays the server final score, including zero and N/A',()=>{expect(kpiDisplayScore({rawScore:85.83,adjustedScore:90,finalScore:90})).toBe(90);expect(kpiDisplayScore({rawScore:0,finalScore:0})).toBe(0);expect(kpiDisplayScore({rawScore:null})).toBeNull()})
 it('keeps admin calculation independent of forbidden business score reads',()=>{expect(canReadKpiScores('ADMIN')).toBe(false);expect(canReadKpiScores('DEPT_HEAD')).toBe(true);expect(canReadKpiScores('EMPLOYEE')).toBe(false)})
 it('offers the accepted foreign collaborator for targeted rework',()=>{expect(reworkDepartmentOptions({subTasks:[{deptId:3,deptName:'主办'},{deptId:5,deptName:'跨公司协办'},{deptId:5}]}).map(d=>d.id)).toEqual([3,5])})
 it('maps PUBLISHED status and safely handles invalid dates',()=>{expect(statuses.PUBLISHED).toBe('已发布');expect(date('not-a-date')).toBe('—');expect(date(null)).toBe('—')})
 it('retries once with a fresh token on CSRF_INVALID without reusing the stale header',async()=>{
  let csrfCalls=0
  const postTokens:string[]=[]
  transport.defaults.adapter=async config=>{
   if(config.url==='/auth/csrf'){
    csrfCalls++
    return {...envelope({token:`token-${csrfCalls}`,headerName:'X-CSRF-TOKEN'}),config}
   }
   const sent=config.headers?.get?.('X-CSRF-TOKEN')??(config.headers as any)?.['X-CSRF-TOKEN']
   postTokens.push(String(sent))
   if(postTokens.length===1){
    return {...envelope(null),config,status:403,data:{code:'CSRF_INVALID',message:'安全令牌已失效'}}
   }
   return {...envelope({ok:true}),config}
  }
  const res=await api.post('/tasks',{title:'retry'})
  expect(res).toEqual({ok:true})
  expect(csrfCalls).toBe(2)
  expect(postTokens).toEqual(['token-1','token-2'])
 })
 it('generates valid v4 UUIDs via randomUuid fallback',()=>{
  const id=randomUuid()
  expect(id).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/)
 })
 it('guards company admin, delegated contexts, and disabled features',()=>{
  expect(guardRoute('/reports',{id:'1',name:'a',accountSuffix:'0001',role:'ADMIN',companyId:'1',scopes:[]})).toBe('/')
  expect(guardRoute('/reports',{id:'1',name:'g',accountSuffix:'0001',role:'ADMIN',companyId:null as any,scopes:[]})).toBe(true)
  expect(guardRoute('/notifications',{id:'2',name:'d',accountSuffix:'0002',role:'DEPT_HEAD',companyId:'1',scopes:[],delegation:{id:1,delegatorId:3,companyId:1,deptId:3,permissions:['receive'],validUntil:'2027-01-01T00:00:00Z'}})).toBe('/tasks')
  expect(guardRoute('/kpi',{id:'3',name:'h',accountSuffix:'0003',role:'DEPT_HEAD',companyId:'1',scopes:[],permissions:['TASK_VIEW']})).toBe('/')
 })
})
