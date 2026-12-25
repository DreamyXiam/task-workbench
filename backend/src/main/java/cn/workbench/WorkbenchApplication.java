package cn.workbench;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;
@SpringBootApplication(exclude=org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration.class) @EnableScheduling
public class WorkbenchApplication { public static void main(String[] args){SpringApplication.run(WorkbenchApplication.class,args);} }
