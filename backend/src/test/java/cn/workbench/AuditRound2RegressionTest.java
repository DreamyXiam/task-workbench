package cn.workbench;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static cn.workbench.Records.map;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={
 "spring.datasource.url=jdbc:h2:mem:audit2;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
 "task.bootstrap-password=TestOnly-Synthetic12345",
 "task.totp-key=AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="
})
@org.springframework.test.context.TestExecutionListeners(
 value={org.springframework.test.context.support.DependencyInjectionTestExecutionListener.class,
  org.springframework.test.context.transaction.TransactionalTestExecutionListener.class},
 mergeMode=org.springframework.test.context.TestExecutionListeners.MergeMode.REPLACE_DEFAULTS)
@ActiveProfiles("test") @AutoConfigureMockMvc @Transactional
class AuditRound2RegressionTest {
 @Autowired MockMvc mvc;
 @Autowired Store db;
 @Autowired Records records;
 @Autowired TaskService tasks;
 @Autowired WorkItemService workItems;
 @Autowired AttachmentController attachments;
 @Autowired OrganizationController organizations;
 @Autowired OrganizationChangesController orgChanges;
 @Autowired KpiController kpi;
 @Autowired Writes writes;
 @Autowired Crypto crypto;
 @Autowired PasswordEncoder passwords;
 @Autowired JdbcTemplate jdbc;

 final Policy.Actor leader=new Policy.Actor(2,"COMPANY_LEADER",1,null,2);
 final Policy.Actor head=new Policy.Actor(3,"DEPT_HEAD",1,3,3);
 final Policy.Actor employee=new Policy.Actor(4,"EMPLOYEE",1,3,4);

 MockHttpSession sessionFor(String account,boolean totpVerified){
  var user=db.userByAccount(account);
  db.password(Jsons.number(user.get("id")),passwords.encode("Audit2-TestPassword123"));
  user=db.user(Jsons.number(user.get("id")));
  var session=new MockHttpSession();
  session.setAttribute("uid",Jsons.number(user.get("id")));
  session.setAttribute("sessionVersion",Jsons.integer(user.get("sessionVersion")));
  session.setAttribute("scopeId",Jsons.number(db.scopes(Jsons.number(user.get("id"))).getFirst().get("id")));
  session.setAttribute("totpVerified",totpVerified);
  session.setAttribute("passwordAt",System.currentTimeMillis());
  if(totpVerified)session.setAttribute("totpAt",System.currentTimeMillis());
  return session;
 }

 MockHttpServletRequest req(long uid,long scope,boolean freshTotp){
  var q=new MockHttpServletRequest();
  q.getSession().setAttribute("uid",uid);
  q.getSession().setAttribute("scopeId",scope);
  if(freshTotp)q.getSession().setAttribute("totpAt",System.currentTimeMillis());
  q.addHeader("Idempotency-Key",UUID.randomUUID().toString());
  return q;
 }

 long id(Map<String,Object> m){return Jsons.number(m.get("id"));}

 @Test void percentEncodedApiPathCannotBypassTotpPasswordOrRolePermissions()throws Exception{
  var encodedReq=new MockHttpServletRequest("GET","/%61pi/v1/tasks");
  assertThat(RolePermissions.path(encodedReq)).isEqualTo("/api/v1/tasks");
  assertThat(RolePermissions.required(encodedReq)).isEqualTo("TASK_VIEW");
  var unmapped=new MockHttpServletRequest("GET","/other/path");
  assertThat(RolePermissions.required(unmapped)).isEqualTo("UNMAPPED");
  var leaveReq=new MockHttpServletRequest("POST","/api/v1/organization/delegations/leave");
  assertThat(RolePermissions.required(leaveReq)).isNull();

  var unverifiedLeader=sessionFor("demo.leader",false);
  mvc.perform(get("/api/v1/tasks").with(r->{r.setRequestURI("/%61pi/v1/tasks");return r;}).session(unverifiedLeader))
   .andExpect(status().isForbidden())
   .andExpect(jsonPath("$.code").value("TOTP_REQUIRED"));

  jdbc.update("UPDATE app_user SET must_change_password=TRUE WHERE account='demo.employee'");
  var empUser=db.userByAccount("demo.employee");
  var mustChangeSession=new MockHttpSession();
  mustChangeSession.setAttribute("uid",Jsons.number(empUser.get("id")));
  mustChangeSession.setAttribute("sessionVersion",Jsons.integer(empUser.get("sessionVersion")));
  mustChangeSession.setAttribute("scopeId",Jsons.number(db.scopes(Jsons.number(empUser.get("id"))).getFirst().get("id")));
  mvc.perform(get("/api/v1/tasks").with(r->{r.setRequestURI("/%61pi/v1/tasks");return r;}).session(mustChangeSession))
   .andExpect(status().isForbidden())
   .andExpect(jsonPath("$.code").value("PASSWORD_CHANGE_REQUIRED"));
 }

 @Test void totpConfirmRejectsTakeoverAfterVictimAlreadyBoundAndIncrementsSessionVersion()throws Exception{
  var sA=sessionFor("demo.leader",false);
  var sB=new MockHttpSession();
  sB.setAttribute("uid",sA.getAttribute("uid"));
  sB.setAttribute("sessionVersion",sA.getAttribute("sessionVersion"));
  sB.setAttribute("scopeId",sA.getAttribute("scopeId"));
  sB.setAttribute("totpVerified",false);
  sB.setAttribute("passwordAt",System.currentTimeMillis());
  mvc.perform(post("/api/v1/auth/totp/setup").session(sA).with(csrf())).andExpect(status().isOk());
  var setupB=mvc.perform(post("/api/v1/auth/totp/setup").session(sB).with(csrf())).andExpect(status().isOk()).andReturn();
  String secretB=tools.jackson.databind.json.JsonMapper.builder().build()
   .readTree(setupB.getResponse().getContentAsString()).at("/data/secret").asString();
  String codeB=Totp.code(secretB,Instant.now().getEpochSecond()/30);
  int versionBefore=Jsons.integer(db.userByAccount("demo.leader").get("sessionVersion"));
  mvc.perform(post("/api/v1/auth/totp/confirm").session(sB).with(csrf()).contentType("application/json")
   .content("{\"code\":\""+codeB+"\"}")).andExpect(status().isOk());
  int versionAfter=Jsons.integer(db.userByAccount("demo.leader").get("sessionVersion"));
  assertThat(versionAfter).isEqualTo(versionBefore+1);
  // Session A has stale sessionVersion -> rejected as unauthorized
  mvc.perform(post("/api/v1/auth/totp/confirm").session(sA).with(csrf()).contentType("application/json")
   .content("{\"code\":\"123456\"}")).andExpect(status().isUnauthorized());
 }

 @Test void changePasswordRequiresFreshTotpForBoundUserAndLocksAfterBadOldPassword()throws Exception{
  var s=sessionFor("demo.leader",true);
  String secret=Totp.secret();
  db.bindInitialTotp(2,crypto.encrypt(secret));
  var refreshed=db.user(2);
  s.setAttribute("sessionVersion",Jsons.integer(refreshed.get("sessionVersion")));
  s.removeAttribute("totpAt");
  mvc.perform(post("/api/v1/auth/change-password").session(s).with(csrf()).contentType("application/json")
   .content("{\"oldPassword\":\"Audit2-TestPassword123\",\"newPassword\":\"NewPass-12345678\"}")).andExpect(status().isForbidden())
   .andExpect(jsonPath("$.code").value("FRESH_TOTP_REQUIRED"));

  s.setAttribute("totpAt",System.currentTimeMillis());
  for(int i=0;i<5;i++){
   mvc.perform(post("/api/v1/auth/change-password").session(s).with(csrf()).contentType("application/json")
    .content("{\"oldPassword\":\"WrongPassword123\",\"newPassword\":\"NewPass-12345678\"}")).andExpect(status().isUnprocessableEntity());
  }
  mvc.perform(post("/api/v1/auth/change-password").session(s).with(csrf()).contentType("application/json")
   .content("{\"oldPassword\":\"Audit2-TestPassword123\",\"newPassword\":\"NewPass-12345678\"}")).andExpect(status().isTooManyRequests());
 }

 @Test void recoveryCodeClearsPreviousTotpFailures()throws Exception{
  var u=Records.map("account","audit2.recover","name","恢复码用户","passwordHash",passwords.encode("Audit2-TestPassword123"),"mustChangePassword",false);
  db.insertUser(u);
  long uid=Jsons.number(u.get("id"));
  db.insertScope(Records.map("userId",uid,"role","EMPLOYEE","companyId",1,"deptId",3));
  db.addRecovery(uid,passwords.encode("RECOVER-TEST-CODE-1"));
  db.incrementTotpFailure(uid,java.sql.Timestamp.from(Instant.now().plus(Duration.ofMinutes(30))));
  var s=sessionFor("audit2.recover",false);
  mvc.perform(post("/api/v1/auth/totp/recover").session(s).with(csrf()).contentType("application/json")
   .content("{\"recoveryCode\":\"RECOVER-TEST-CODE-1\"}")).andExpect(status().isOk());
  assertThat(Jsons.integer(db.user(uid).get("totpFailedAttempts"))).isZero();
 }

 @Test void globalTagAndRuleCanBeEditedAndStrictValidationEnforced(){
  jdbc.update("UPDATE user_scope SET company_id=NULL WHERE user_id=1");
  var gReq=req(1,1,true);
  @SuppressWarnings("unchecked") var createdEnv=(Map<String,Object>)organizations.create("tags",
   map("scope","GLOBAL","name","全局测试标签","deptId",3,"weight",80),gReq);
  @SuppressWarnings("unchecked") var created=(Map<String,Object>)createdEnv.get("data");
  long tagId=id(created);
  var editReq=req(1,1,true);editReq.setMethod("PUT");
  organizations.edit("tags",tagId,map("version",created.get("version"),"name","全局标签已改"),editReq);
  assertThat(records.get(tagId).get("name")).isEqualTo("全局标签已改");

  assertThatThrownBy(()->organizations.create("tags",map("name","a".repeat(101),"deptId",3),req(1,1,true)))
   .isInstanceOf(ApiException.class).extracting("status").isEqualTo(422);
  assertThatThrownBy(()->organizations.create("tags",map("name","无部门标签"),req(1,1,true)))
   .isInstanceOf(ApiException.class).extracting("status").isEqualTo(422);
  assertThatThrownBy(()->organizations.create("rules",map("name","坏优先级规则","deptId",3,"priority","abc"),req(1,1,true)))
   .isInstanceOf(ApiException.class).extracting("status").isEqualTo(422);
 }

 @Test void futureTimestampsBeyondMysql2038AreRejected(){
  assertThatThrownBy(()->tasks.create(leader,map("title","远期任务","content","测试","companyId",1,"hostDeptId",3,"deadline","2099-12-31T00:00:00Z")))
   .isInstanceOf(ApiException.class).extracting("status").isEqualTo(422);
  assertThatThrownBy(()->OrganizationChangesController.nullableInstant("2099-12-31T00:00:00Z"))
   .isInstanceOf(ApiException.class).extracting("status").isEqualTo(422);
 }

 @Test void calendarPolicyHandlesNullDispatchedAtAndSecondRoundingWithout422(){
  var sub=map("id",10L,"taskId",1L,"deptId",3,"ownerId",4L,"status","ACCEPTED",
   "deadline","2020-01-10T00:00:00Z","submittedAt","2020-01-09T00:00:00Z",
   "firstReceivedAt","2020-01-08T10:00:00.000Z","dispatchedAt","2020-01-08T10:00:00.400Z",
   "everOverdue",true,"rejectCount",0);
  var res=CalendarPolicy.score(List.of(sub),CalendarPolicy.baseline(),Kpi.WEIGHTS,Map.of("NORMAL",BigDecimal.ONE),Map.of());
  @SuppressWarnings("unchecked") var metrics=(Map<String,Object>)res.get("metrics");
  assertThat(KpiController.decimal(metrics.get("responseHours"))).isEqualByComparingTo("0");
  assertThat(KpiController.decimal(metrics.get("timelyRate"))).isEqualByComparingTo("0");
  assertThat(KpiController.decimal(metrics.get("overdueRate"))).isEqualByComparingTo("100");

  var collab=new HashMap<String,Object>(sub);
  collab.put("dispatchedAt",null);
  collab.put("createdAt","2020-01-08T08:00:00Z");
  collab.put("everOverdue",false);
  var res2=CalendarPolicy.score(List.of(collab),CalendarPolicy.baseline(),Kpi.WEIGHTS,Map.of("NORMAL",BigDecimal.ONE),Map.of());
  @SuppressWarnings("unchecked") var metrics2=(Map<String,Object>)res2.get("metrics");
  assertThat(KpiController.decimal(metrics2.get("responseHours"))).isEqualByComparingTo("2");
 }

 @Test void globalActorAuditHashRecomputesCleanlyFromStoredColumns(){
  var global=new Policy.Actor(1,"ADMIN",null,null,1);
  writes.audit(global,"AUDIT_HASH_CHECK",42L);
  var row=jdbc.queryForMap("SELECT * FROM audit_event WHERE action='AUDIT_HASH_CHECK' ORDER BY id DESC LIMIT 1");
  String expected=Writes.sha(row.get("previous_hash")+"|"+row.get("actor_id")+"|"+row.get("company_id")+"|"+row.get("action")+"|"+row.get("object_id")+"|"+row.get("trace_id"));
  assertThat(row.get("company_id")).isEqualTo(0);
  assertThat(row.get("event_hash")).isEqualTo(expected);
 }

 @Test void transferRemovesPreviousOwnerFromSubTaskAssignees(){
  var task=tasks.create(leader,map("title","转交权限回收测试","content","测试","companyId",1,"hostDeptId",3,"deadline",Instant.now().plusSeconds(3600).toString()));
  tasks.taskAction(leader,id(task),"confirm-assign",Map.of());
  var sub=records.children(id(task),"SUB_TASK").getFirst();long sid=id(sub);
  tasks.subAction(head,sid,"receive",Map.of());
  tasks.subAction(head,sid,"assign",map("ownerId",4,"userIds",List.of(4)));
  assertThat(db.assignees(sid)).contains(4L);
  tasks.subAction(head,sid,"transfer",map("userId",3,"version",records.get(sid).get("version"),"reason","交接回收"));
  assertThat(db.assignees(sid)).doesNotContain(4L).contains(3L);
  assertThatThrownBy(()->tasks.subAction(employee,sid,"progress",map("percent",10,"note","越权"))).isInstanceOf(ApiException.class);
 }

 @Test void attachmentMutationsBlockedWhenSubmittedOrPendingAcceptance()throws Exception{
  var task=tasks.create(leader,map("title","附件冻结测试","content","测试","companyId",1,"hostDeptId",3,"deadline",Instant.now().plusSeconds(3600).toString()));
  tasks.taskAction(leader,id(task),"confirm-assign",Map.of());
  var sub=records.children(id(task),"SUB_TASK").getFirst();long sid=id(sub);
  tasks.subAction(head,sid,"receive",Map.of());
  var file=new MockMultipartFile("file","evidence.txt","text/plain","proof".getBytes());
  @SuppressWarnings("unchecked") var up=(Map<String,Object>)((Map<String,Object>)attachments.upload(file,id(task),sid,req(3,3,true))).get("data");
  long fileId=id(up);
  tasks.subAction(head,sid,"submit",map("version",records.get(sid).get("version"),"summary","提交成果"));
  assertThatThrownBy(()->attachments.upload(file,id(task),sid,req(3,3,true))).isInstanceOf(ApiException.class).extracting("status").isEqualTo(409);
  assertThatThrownBy(()->attachments.delete(fileId,req(3,3,true))).isInstanceOf(ApiException.class).extracting("status").isEqualTo(409);
  tasks.taskAction(head,id(task),"summarize",map("version",records.get(id(task)).get("version")));
  assertThatThrownBy(()->attachments.upload(file,id(task),null,req(3,3,true))).isInstanceOf(ApiException.class).extracting("status").isEqualTo(409);
 }

 @Test void workItemCreationRejectedOnDraftTaskAndMatchingDoesNotCollapseBlankCode(){
  var task=tasks.create(leader,map("title","草稿工作项拦截","content","测试","companyId",1,"hostDeptId",3,"deadline",Instant.now().plusSeconds(3600).toString()));
  assertThatThrownBy(()->workItems.create(leader,id(task),map("deptId",3,"title","草稿子项","ownerId",4,"deadline",Instant.now().plusSeconds(1800).toString())))
   .isInstanceOf(ApiException.class).extracting("status").isEqualTo(409);

  var engine=new MatchingEngine();
  var dept=map("id",3L,"companyId",1,"name","办公室","enabled",true);
  var tag1=map("id",101L,"companyId",1,"deptId",3L,"code","","name","预算审批","keywords",List.of("预算"),"weight",100,"enabled",true);
  var tag2=map("id",102L,"companyId",1,"deptId",3L,"code",null,"name","合同审查","keywords",List.of("合同"),"weight",100,"enabled",true);
  var res=engine.match(1,"预算与合同","需要预算和合同审核",List.of(dept),List.of(tag1,tag2),List.of());
  @SuppressWarnings("unchecked") var suggestions=(List<Map<String,Object>>)res.get("suggestions");
  assertThat(suggestions).hasSize(1);
  assertThat(Jsons.integer(suggestions.getFirst().get("score"))).isEqualTo(200);
 }

 @Test void kpiAdjustAndResolveRequireVersionAndTasksFilterByCompanyId()throws Exception{
  var template=records.list("KPI_TEMPLATE",null,null).getFirst();
  var run=kpi.run(new Policy.Actor(1,"ADMIN",1,null,1),map("companyId",1,"period","2020-06","templateId",template.get("id"),"simulation",false));
  var score=records.list("KPI_SCORE",1,3).stream().filter(s->Jsons.number(s.get("runId"))==id(run)).findFirst().orElseThrow();
  var unlockReq=req(1,1,true);kpi.unlock(id(run),map("reason","测试解锁"),unlockReq);
  assertThat(kpi.scoresData(leader,"2020-06",1)).anySatisfy(s->{if(id(s)==id(score))assertThat(s.get("locked")).isEqualTo(false);});
  assertThatThrownBy(()->kpi.adjust(id(score),map("score",90,"reason","缺版本"),req(2,2,true)))
   .isInstanceOf(ApiException.class).extracting("status").isEqualTo(422);
  kpi.adjust(id(score),map("version",score.get("version"),"score",90,"reason","带版本"),req(2,2,true));

  var groupLeader=sessionFor("demo.group",true);
  tasks.create(new Policy.Actor(7,"GROUP_LEADER",null,null,7),map("title","乙公司专属","content","测试","companyId",2,"hostDeptId",5,"deadline",Instant.now().plusSeconds(3600).toString()));
  tasks.create(leader,map("title","甲公司专属","content","测试","companyId",1,"hostDeptId",3,"deadline",Instant.now().plusSeconds(3600).toString()));
  mvc.perform(get("/api/v1/tasks").session(groupLeader).param("companyId","2"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.data.total").value(1))
   .andExpect(jsonPath("$.data.items[0].title").value("乙公司专属"));
 }

 @Test void notificationsReadAllMarksOnlyVisibleUnread()throws Exception{
  jdbc.update("INSERT INTO notification(outbox_id,user_id,company_id,title,is_read) VALUES(?,?,?,?,?)",30001,4,1,"可见未读",false);
  jdbc.update("INSERT INTO notification(outbox_id,user_id,company_id,title,is_read) VALUES(?,?,?,?,?)",30002,4,2,"外司未读",false);
  var empSession=sessionFor("demo.employee",true);
  mvc.perform(post("/api/v1/notifications/read-all").session(empSession).with(csrf()).header("Idempotency-Key",UUID.randomUUID().toString()).contentType("application/json").content("{}"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.data.updated").value(1));
  assertThat(jdbc.queryForObject("SELECT is_read FROM notification WHERE outbox_id=30001",Boolean.class)).isTrue();
  assertThat(jdbc.queryForObject("SELECT is_read FROM notification WHERE outbox_id=30002",Boolean.class)).isFalse();
 }
}
