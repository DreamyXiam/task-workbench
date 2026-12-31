package cn.workbench;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
@SpringBootApplication(exclude=org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration.class)
public class WorkbenchApplication {
 @Configuration @ConditionalOnProperty(name="task.jobs-enabled",havingValue="true",matchIfMissing=true) @EnableScheduling static class SchedulingConfig {}
 public static void main(String[] args){SpringApplication.run(WorkbenchApplication.class,args);}
}
