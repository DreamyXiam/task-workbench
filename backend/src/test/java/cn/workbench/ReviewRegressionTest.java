package cn.workbench;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.*;
import java.util.concurrent.*;
import java.time.*;
import static org.assertj.core.api.Assertions.*;
import static cn.workbench.Records.map;
@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:review;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","task.bootstrap-password=TestOnly-Synthetic12345","task.totp-key=AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="})
@org.springframework.test.context.TestExecutionListeners(value={org.springframework.test.context.support.DependencyInjectionTestExecutionListener.class,org.springframework.test.context.transaction.TransactionalTestExecutionListener.class},mergeMode=org.springframework.test.context.TestExecutionListeners.MergeMode.REPLACE_DEFAULTS)
@ActiveProfiles("test") @Transactional class ReviewRegressionTest {
 @Autowired TaskService tasks; @Autowired Records records; @Autowired Store db; @Autowired Policy policy;
 @Autowired KpiController kpi; @Autowired AttachmentController attachments; @Autowired Writes writes; @Autowired WorkItemService workItems;
 @Autowired Jobs jobs; @Autowired Jsons json; @Autowired PlatformTransactionManager manager; @Autowired JdbcTemplate jdbc;
 final Policy.Actor leader=new Policy.Actor(2,"COMPANY_LEADER",1,null,2), head=new Policy.Actor(3,"DEPT_HEAD",1,3,3), employee=new Policy.Actor(4,"EMPLOYEE",1,3,4), admin=new Policy.Actor(1,"ADMIN",1,null,1);
 long id(Map<String,Object>x){return Jsons.number(x.get("id"));}
 Map<String,Object> create(){return tasks.create(leader,map("title","Review synthetic task","content","Synthetic only","companyId",1,"hostDeptId",3,"collaboratorDeptIds",List.of(4),"deadline",Instant.now().plusSeconds(3600).toString()));}
 MockHttpServletRequest request(long user,long scope){var q=new MockHttpServletRequest();q.getSession().setAttribute("uid",user);q.getSession().setAttribute("scopeId",scope);return q;}
 @Test void malformedGlobalRoleDoesNotGrantAnyCompany(){assertThat(Domain.companyAllowed("GROUP_LEADER",1,2)).isFalse();}
 @Test void departmentRunResponseNeverContainsForeignTaskSnapshot(){
  var task=create();var sub=records.children(id(task),"SUB_TASK").stream().filter(s->Jsons.integer(s.get("deptId"))==4).findFirst().orElseThrow();
  sub.put("deadline","2020-04-20T00:00:00Z");sub.put("summary","PRIVATE_OTHER_DEPARTMENT_RESULT");records.save(sub);
  var template=records.list("KPI_TEMPLATE",null,null).getFirst();
  kpi.run(admin,map("companyId",1,"period","2020-04","templateId",template.get("id"),"simulation",true));
  assertThat(json.write(kpi.runs(request(3,3),1))).doesNotContain("PRIVATE_OTHER_DEPARTMENT_RESULT").doesNotContain("inputSnapshot");
 }
 @Test void taskLevelAttachmentStillRequiresDepartmentPermission(){
  var task=create();tasks.taskAction(leader,id(task),"confirm-assign",Map.of());
  var host=records.children(id(task),"SUB_TASK").stream().filter(s->Jsons.integer(s.get("deptId"))==3).findFirst().orElseThrow();
  tasks.subAction(head,id(host),"receive",Map.of());tasks.subAction(head,id(host),"assign",map("userIds",List.of(4),"ownerId",4));
  var file=records.create("ATTACHMENT",1,4,id(task),5L,"CLEAN",map("subTaskId",null,"uploaderId",5,"storageKey","synthetic.bin","originalName","result.txt","mimeType","text/plain","sizeBytes",5,"sha256","0".repeat(64),"scanStatus","CLEAN"));
  assertThatThrownBy(()->attachments.authorized(employee,id(file))).isInstanceOf(ApiException.class);
 }
 @Test void kpiDoesNotChargeOtherDepartmentForParentLateness(){
  var s=map("status","ACCEPTED","deadline","2020-01-10T00:00:00Z","submittedAt","2020-01-09T00:00:00Z","firstReceivedAt","2020-01-08T00:00:00Z","dispatchedAt","2020-01-08T00:00:00Z","rejectCount",0,"everOverdue",false,"parentEverOverdue",true);
  assertThat(KpiController.decimal(KpiController.metrics(List.of(s)).get("overdueRate"))).isEqualByComparingTo("0");
 }
 @Test void reworkRateUsesAcceptedTasksAsItsDenominator(){
  var a=map("status","ACCEPTED","deadline","2020-01-10T00:00:00Z","submittedAt","2020-01-09T00:00:00Z","rejectCount",1);
  var b=map("status","IN_PROGRESS","deadline","2020-01-10T00:00:00Z","rejectCount",0);
  assertThat(KpiController.decimal(KpiController.metrics(List.of(a,b)).get("reworkRate"))).isEqualByComparingTo("100");
 }
 @Test @Transactional(propagation=Propagation.NOT_SUPPORTED) void concurrentAuditReadsKeepOneChain() throws Exception {
  try(var pool=Executors.newFixedThreadPool(6)){var start=new CountDownLatch(1);var work=new ArrayList<Future<?>>();
   for(int i=0;i<30;i++){final int n=i;work.add(pool.submit(()->{try{start.await();writes.audit(head,"SYNTHETIC_PARALLEL_READ",n);}catch(InterruptedException e){Thread.currentThread().interrupt();throw new RuntimeException(e);}}));}start.countDown();for(var f:work)f.get(20,TimeUnit.SECONDS);
  }
  var rows=jdbc.queryForList("SELECT previous_hash,event_hash FROM audit_event ORDER BY id");String previous="GENESIS";
  for(var row:rows){assertThat(row.get("previous_hash")).isEqualTo(previous);previous=String.valueOf(row.get("event_hash"));}
  assertThat(jdbc.queryForObject("SELECT last_hash FROM audit_chain_anchor WHERE id=1",String.class)).isEqualTo(previous);
 }
 @Test void regularSchedulerCatchesMissedMonthlySettlementOnce(){
  var scheduler=new Jobs(db,records,kpi,manager,true);scheduler.reminders();var template=records.list("KPI_TEMPLATE",null,null).getFirst();var key=map("company",1,"period",YearMonth.now(ZoneId.of("Asia/Shanghai")).minusMonths(1).toString(),"template",template.get("id"));
  assertThat(db.runFor(key)).isNotNull();long first=db.runFor(key);scheduler.reminders();assertThat(db.runFor(key)).isEqualTo(first);
 }
 @Test void unassignedEmployeeNeverReceivesTaskMetadata(){
  var task=create();
  assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification_outbox WHERE task_id=? AND recipient_id=4",Long.class,id(task))).isZero();
  tasks.taskAction(leader,id(task),"confirm-assign",Map.of());
  assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification_outbox WHERE task_id=? AND recipient_id=4",Long.class,id(task))).isZero();
 }

 @Test void globalTagsUseNullableRelationalScope(){var tag=records.create("TAG",0,3,null,1L,"ACTIVE",map("name","全局标签","weight",100));assertThat(tag.get("companyId")).isNull();assertThat(records.list("TAG",0,null)).anyMatch(t->id(t)==id(tag));}
 @Test void employeeCannotUploadTaskLevelBriefingAttachment(){
  var task=create();tasks.taskAction(leader,id(task),"confirm-assign",Map.of());
  var host=records.children(id(task),"SUB_TASK").stream().filter(s->Jsons.integer(s.get("deptId"))==3).findFirst().orElseThrow();
  tasks.subAction(head,id(host),"receive",Map.of());tasks.subAction(head,id(host),"assign",map("userIds",List.of(4),"ownerId",4));
  var req=request(4,4);req.addHeader("Idempotency-Key",UUID.randomUUID().toString());
  var file=new org.springframework.mock.web.MockMultipartFile("file","brief.txt","text/plain","hello".getBytes());
  assertThatThrownBy(()->attachments.upload(file,id(task),null,req)).isInstanceOf(ApiException.class).extracting(e->((ApiException)e).status).isEqualTo(403);
 }
 @Test void originCompanyLeaderCannotEnumerateForeignCollaborationMembers(){
  var task=tasks.create(leader,map("title","Cross company check","content","Synthetic","companyId",1,"hostDeptId",3,"collaboratorDeptIds",List.of(5),"deadline",Instant.now().plusSeconds(3600).toString()));
  tasks.taskAction(leader,id(task),"confirm-assign",Map.of());
  var col=records.children(id(task),"COLLABORATION_REQUEST").getFirst();
  var foreignLeader=new Policy.Actor(6,"COMPANY_LEADER",2,null,6);
  tasks.collaboration(foreignLeader,id(col),"accept",Map.of());
  assertThatThrownBy(()->workItems.members(leader,id(task),5)).isInstanceOf(ApiException.class).extracting(e->((ApiException)e).status).isEqualTo(403);
  assertThat(workItems.members(foreignLeader,id(task),5)).isNotNull();
 }
 @Test void extensionlessFilenameIsRejectedAndMimeAliasesAccepted(){
  assertThatThrownBy(()->AttachmentController.validate("txt","hello".getBytes(),"text/plain")).isInstanceOf(ApiException.class);
  assertThat(AttachmentController.validate("note.txt","hello".getBytes(),"text/plain; charset=utf-8")).isEqualTo("text/plain");
 }
 @Test void cancelTaskCascadesToWorkItemsAndBlocksComment(){
  var task=create();tasks.taskAction(leader,id(task),"confirm-assign",Map.of());
  var item=workItems.create(head,id(task),map("deptId",3,"ownerId",4,"title","整理材料","deadline",Instant.now().plusSeconds(1800).toString()));
  var current=records.get(id(task));
  tasks.taskAction(leader,id(task),"cancel",map("version",current.get("version"),"reason","取消测试"));
  assertThat(records.get(id(item)).get("status")).isEqualTo("CANCELLED");
  assertThatThrownBy(()->tasks.comment(leader,id(task),map("content","已取消任务留言"))).isInstanceOf(ApiException.class).extracting(e->((ApiException)e).status).isEqualTo(409);
 }
 @Test void projectionSqlRejectsInvalidColumnNames(){
  assertThatThrownBy(()->ProjectionSql.insert(map("table","task","values",map("id; DROP TABLE task",1)))).isInstanceOf(IllegalArgumentException.class);
 }
 @Autowired OrganizationController organizations;
 @Test void kpiUnlockStripsInputSnapshot(){
  var template=records.list("KPI_TEMPLATE",null,null).getFirst();
  var run=kpi.run(admin,map("companyId",1,"period","2020-05","templateId",template.get("id"),"simulation",false));
  var req=request(1,1);req.getSession().setAttribute("totpAt",System.currentTimeMillis());req.addHeader("Idempotency-Key",UUID.randomUUID().toString());
  @SuppressWarnings("unchecked") var env=(Map<String,Object>)kpi.unlock(id(run),map("reason","复核测试"),req);
  @SuppressWarnings("unchecked") var data=(Map<String,Object>)env.get("data");
  assertThat(data).doesNotContainKey("inputSnapshot");
 }
 @Test void multilineCsvFormulaInjectionIsEscaped(){
  assertThat(Domain.csv("=HYPERLINK(\"http://x\")\n备注")).isEqualTo("\"'=HYPERLINK(\"\"http://x\"\")\n备注\"");
  assertThat(Domain.csv("\n+SUM(A1:A2)\nline2")).startsWith("\"'\n+SUM");
 }
 @Test void remindersDoNotFlagSubmittedSubtaskOrPendingAcceptanceAsOverdue(){
  var task=create();tasks.taskAction(leader,id(task),"confirm-assign",Map.of());
  var host=records.children(id(task),"SUB_TASK").stream().filter(s->Jsons.integer(s.get("deptId"))==3).findFirst().orElseThrow();
  var collab=records.children(id(task),"SUB_TASK").stream().filter(s->Jsons.integer(s.get("deptId"))==4).findFirst().orElseThrow();
  var otherHead=new Policy.Actor(5,"DEPT_HEAD",1,4,5);
  tasks.subAction(head,id(host),"receive",Map.of());tasks.subAction(head,id(host),"submit",map("version",records.get(id(host)).get("version"),"summary","按时提交"));
  tasks.subAction(otherHead,id(collab),"receive",Map.of());tasks.subAction(otherHead,id(collab),"submit",map("version",records.get(id(collab)).get("version"),"summary","按时提交"));
  tasks.taskAction(head,id(task),"summarize",map("version",records.get(id(task)).get("version")));
  var h=records.get(id(host));h.put("deadline","2020-01-01T00:00:00Z");records.save(h);
  var t=records.get(id(task));t.put("deadline","2020-01-01T00:00:00Z");records.save(t);
  jobs.reminders();
  assertThat(records.get(id(task)).get("everOverdue")).isEqualTo(false);
  assertThat(records.get(id(host)).get("everOverdue")).isEqualTo(false);
 }
 @Test void adminValidatesCompanyCodeUniquenessWeightRangeAndPagination(){
  var gReq=request(1,1);gReq.getSession().setAttribute("totpAt",System.currentTimeMillis());
  var globalScope=map("userId",1,"role","ADMIN","companyId",null,"deptId",null);db.insertScope(globalScope);
  gReq.getSession().setAttribute("scopeId",globalScope.get("id"));gReq.addHeader("Idempotency-Key",UUID.randomUUID().toString());
  assertThatThrownBy(()->organizations.create("companies",map("code","demoa","name","重复编码"),gReq)).isInstanceOf(ApiException.class).extracting(e->((ApiException)e).status).isEqualTo(409);
  var badWeightReq=request(1,1);badWeightReq.getSession().setAttribute("totpAt",System.currentTimeMillis());badWeightReq.addHeader("Idempotency-Key",UUID.randomUUID().toString());
  assertThatThrownBy(()->organizations.create("tags",map("name","超限权重","deptId",3,"weight",1001),badWeightReq)).isInstanceOf(ApiException.class).extracting(e->((ApiException)e).status).isEqualTo(422);
  var listReq=request(1,1);
  @SuppressWarnings("unchecked") var env=(Map<String,Object>)organizations.adminList("tags",listReq,1,10,"财务");
  @SuppressWarnings("unchecked") var paged=(Map<String,Object>)env.get("data");
  assertThat(paged).containsKey("items").containsKey("total");
 }
 @Test void attachmentDeleteRetryWithSameIdempotencyKeyReplaysSuccess() throws Exception {
  var task=create();tasks.taskAction(leader,id(task),"confirm-assign",Map.of());
  var req=request(3,3);req.addHeader("Idempotency-Key",UUID.randomUUID().toString());
  var file=new org.springframework.mock.web.MockMultipartFile("file","brief.txt","text/plain","hello".getBytes());
  @SuppressWarnings("unchecked") var uploaded=(Map<String,Object>)((Map<String,Object>)attachments.upload(file,id(task),null,req)).get("data");
  long fileId=id(uploaded);
  var delReq1=request(3,3);String key=UUID.randomUUID().toString();delReq1.setMethod("DELETE");delReq1.setRequestURI("/api/v1/attachments/"+fileId);delReq1.addHeader("Idempotency-Key",key);
  var delReq2=request(3,3);delReq2.setMethod("DELETE");delReq2.setRequestURI("/api/v1/attachments/"+fileId);delReq2.addHeader("Idempotency-Key",key);
  attachments.delete(fileId,delReq1);
  @SuppressWarnings("unchecked") var replay=(Map<String,Object>)attachments.delete(fileId,delReq2);
  assertThat(replay.get("code")).isEqualTo("OK");
 }
 @Test void commentRejectsCrossCompanyMentionAndIncludesAuthorName(){
  var task=create();
  assertThatThrownBy(()->tasks.comment(leader,id(task),map("content","跨司提及","mentions",List.of(6)))).isInstanceOf(ApiException.class).extracting(e->((ApiException)e).status).isEqualTo(422);
  tasks.comment(leader,id(task),map("content","正常意见","mentions",List.of(3)));
  @SuppressWarnings("unchecked") var comments=(List<Map<String,Object>>)tasks.detail(leader,id(task)).get("comments");
  assertThat(comments).singleElement().satisfies(c->assertThat(c.get("authorName")).isNotNull());
 }
 @Test void acceptedCollaborationExposesViewTaskAndExtendRejectsPendingReceive(){
  var task=tasks.create(leader,map("title","Collab view check","content","Synthetic","companyId",1,"hostDeptId",3,"collaboratorDeptIds",List.of(5),"deadline",Instant.now().plusSeconds(3600).toString()));
  tasks.taskAction(leader,id(task),"confirm-assign",Map.of());
  var col=records.children(id(task),"COLLABORATION_REQUEST").getFirst();
  var foreignLeader=new Policy.Actor(6,"COMPANY_LEADER",2,null,6);
  tasks.collaboration(foreignLeader,id(col),"accept",Map.of());
  assertThat(tasks.collaborations(foreignLeader)).anyMatch(c->((List<?>)c.get("allowedActions")).contains("view-task"));
  var host=records.children(id(task),"SUB_TASK").stream().filter(s->Jsons.integer(s.get("deptId"))==3).findFirst().orElseThrow();
  assertThatThrownBy(()->tasks.subAction(head,id(host),"extend",map("deadline",Instant.now().plusSeconds(7200).toString(),"reason","未接收延期"))).isInstanceOf(ApiException.class).extracting(e->((ApiException)e).status).isEqualTo(409);
 }
 @Test void nullAndFractionalJsonNumbersFailValidationInsteadOf500(){
  assertThatThrownBy(()->Jsons.integer(null)).isInstanceOf(ApiException.class).extracting(e->((ApiException)e).status).isEqualTo(422);
  assertThatThrownBy(()->Jsons.integer("1.5")).isInstanceOf(ApiException.class).extracting(e->((ApiException)e).status).isEqualTo(422);
 }
}