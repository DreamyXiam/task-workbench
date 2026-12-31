package cn.workbench;
import org.springframework.stereotype.Component;import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;import org.springframework.context.annotation.Bean;import org.springframework.scheduling.TaskScheduler;import org.springframework.scheduling.annotation.Scheduled;import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;import org.springframework.transaction.support.TransactionTemplate;import org.springframework.transaction.PlatformTransactionManager;import org.springframework.beans.factory.annotation.Value;import java.time.*;import java.util.*;
@Component public class Jobs {
 static final ZoneId SHANGHAI=ZoneId.of("Asia/Shanghai");
 final Store db;final Records r;final KpiController kpi;final TransactionTemplate tx;final boolean enabled;
 public Jobs(Store d,Records r,KpiController k,PlatformTransactionManager manager,@Value("${task.jobs-enabled:true}")boolean enabled){db=d;this.r=r;kpi=k;tx=new TransactionTemplate(manager);this.enabled=enabled;}
 @Bean @ConditionalOnProperty(name="task.jobs-enabled",havingValue="true",matchIfMissing=true) static TaskScheduler taskScheduler(){var scheduler=new ThreadPoolTaskScheduler();scheduler.setPoolSize(3);scheduler.setThreadNamePrefix("wb-job-");scheduler.setWaitForTasksToCompleteOnShutdown(true);scheduler.setAwaitTerminationSeconds(10);return scheduler;}
 @Scheduled(fixedDelayString="${TASK_OUTBOX_DELAY_MS:5000}") public void outbox(){if(!enabled)return;try{new WecomDelivery(db,r,tx).run();}catch(Exception e){java.util.logging.Logger.getLogger(Jobs.class.getName()).severe("OUTBOX_WORKER_FAILED");}}

 @Scheduled(fixedDelayString="${TASK_JOB_DELAY_MS:60000}") public void reminders(){if(!enabled)return;Instant now=Instant.now();Map<Long,Map<String,Object>> taskCache=new HashMap<>();
  for(var raw:db.activeSubTasks()){
   var sub=r.view(raw,true);
   if(Set.of("SUBMITTED","ACCEPTED","CANCELLED").contains(sub.get("status"))||Boolean.TRUE.equals(sub.get("gapClosed")))continue;
   var task=taskCache.computeIfAbsent(Jsons.number(sub.get("taskId")),r::get);
   if(Set.of("DRAFT","PENDING_ACCEPTANCE","PENDING_ACCEPTANCE_WITH_GAP","COMPLETED","CANCELLED").contains(task.get("status")))continue;
   Instant deadline=Records.instant(sub.get("deadline"));String type=null;
   if(deadline.isBefore(now))type="OVERDUE-"+LocalDate.now(SHANGHAI);
   else if(deadline.isBefore(now.plus(Duration.ofHours(24))))type="DUE24-"+deadline.toEpochMilli();
   else if("PENDING_RECEIVE".equals(sub.get("status"))){
    Instant dispatched=sub.get("dispatchedAt")==null?Records.instant(sub.get("createdAt")):Records.instant(sub.get("dispatchedAt"));
    if(dispatched.plus(Duration.ofHours(48)).isBefore(now))type="UNRECEIVED48";
    else if(dispatched.plus(Duration.ofHours(24)).isBefore(now))type="UNRECEIVED24";
   }
   if(type!=null){
    String event=type;
    once("REMINDER-"+sub.get("id")+"-"+type,()->{
     var current=r.lock(Jsons.number(task.get("id")));
     var lateSub=r.lock(Jsons.number(sub.get("id")));
     if(Set.of("SUBMITTED","ACCEPTED","CANCELLED").contains(lateSub.get("status"))||Boolean.TRUE.equals(lateSub.get("gapClosed")))return;
     if(Set.of("DRAFT","PENDING_ACCEPTANCE","PENDING_ACCEPTANCE_WITH_GAP","COMPLETED","CANCELLED").contains(current.get("status")))return;
     Instant latestDeadline=Records.instant(lateSub.get("deadline"));
     if(event.startsWith("OVERDUE-")&&!latestDeadline.isBefore(now))return;
     if(latestDeadline.isBefore(now)){
      if(!Boolean.TRUE.equals(current.get("everOverdue"))){current.put("everOverdue",true);r.save(current);}
      boolean wasOverdue=Boolean.TRUE.equals(lateSub.get("everOverdue"));
      TaskService.preserveSubOverdue(lateSub);
      if(!wasOverdue&&Boolean.TRUE.equals(lateSub.get("everOverdue")))r.save(lateSub);
     }
     int companyId=Jsons.integer(sub.get("companyId")),deptId=Jsons.integer(sub.get("deptId"));
     Set<Long> users=new HashSet<>(db.activeDeptHeads(companyId,deptId));
     for(long uid:db.assignees(Jsons.number(sub.get("id")))){
      var u=db.user(uid);
      if(u!=null&&Boolean.TRUE.equals(u.get("enabled"))&&db.scopes(uid).stream().anyMatch(sc->Objects.equals(companyId,sc.get("companyId")==null?null:Jsons.integer(sc.get("companyId")))&&Objects.equals(deptId,sc.get("deptId")==null?null:Jsons.integer(sc.get("deptId")))))users.add(uid);
     }
     for(long uid:users)db.outbox(Records.map("key","JOB-"+sub.get("id")+"-"+event+"-"+uid,"company",companyId,"recipient",uid,"task",task.get("id"),"title","任务提醒："+event));
    });
   }
  }
  lockKpi();monthly();once("PURGE-HISTORY-"+LocalDate.now(SHANGHAI),()->{db.purgeIdempotency(java.sql.Timestamp.from(Instant.now().minus(Duration.ofDays(7))));db.purgeJobs(java.sql.Timestamp.from(Instant.now().minus(Duration.ofDays(90))));db.purgeDeliveries(java.sql.Timestamp.from(Instant.now().minus(Duration.ofDays(30))));db.purgeOutbox(java.sql.Timestamp.from(Instant.now().minus(Duration.ofDays(30))));});
 }
 void lockKpi(){
  for(var raw:db.list("KPI_RUN",null,null)){
   if("LOCKED".equals(raw.get("status"))||"SIMULATION".equals(raw.get("status")))continue;
   var run=r.view(raw,true);
   if(!Boolean.TRUE.equals(run.get("simulation"))&&run.get("lockedAt")==null&&!Records.instant(run.get("publishedAt")).plus(Duration.ofDays(7)).isAfter(Instant.now()))
    once("KPI-LOCK-"+run.get("id"),()->{var current=r.lock(Jsons.number(run.get("id")));current.put("lockedAt",Instant.now().toString());current.put("status","LOCKED");r.save(current);});
  }
 }
 @Scheduled(cron="0 0 2 1 * *",zone="Asia/Shanghai") public void monthly(){if(!enabled)return;YearMonth period=YearMonth.now(SHANGHAI).minusMonths(1);var templates=r.list("KPI_TEMPLATE",null,null).stream().filter(t->Boolean.TRUE.equals(t.get("approved"))).toList();if(templates.isEmpty())return;for(var company:r.list("COMPANY",null,null)){if(!Boolean.TRUE.equals(company.get("enabled")))continue;for(var template:templates)once("KPI-MONTH-"+company.get("id")+"-"+period+"-"+template.get("id"),()->kpi.run(new Policy.Actor(0,"ADMIN",Jsons.integer(company.get("id")),null,0),Records.map("companyId",company.get("id"),"period",period.toString(),"templateId",template.get("id"),"simulation",false)));}}
 void once(String key,Runnable work){if(db.jobExists(key)>0)return;try{tx.execute(status->{db.startJob(key);work.run();db.finishJob(key);return null;});}catch(org.springframework.dao.DuplicateKeyException alreadyDone){}catch(Exception e){java.util.logging.Logger.getLogger(Jobs.class.getName()).severe("JOB_FAILED key="+key+" type="+e.getClass().getSimpleName());}}
}
