package cn.workbench;
import tools.jackson.core.type.TypeReference;import tools.jackson.databind.ObjectMapper;import org.springframework.stereotype.Component;import java.math.BigDecimal;import java.util.*;
@Component public class Jsons {
 private final ObjectMapper mapper;
 public Jsons(ObjectMapper m){mapper=m;}
 public String write(Object v){try{return mapper.writeValueAsString(v);}catch(Exception e){throw new IllegalStateException(e);}}
 public Map<String,Object> map(String s){try{return mapper.readValue(s,new TypeReference<LinkedHashMap<String,Object>>(){});}catch(Exception e){throw new IllegalStateException(e);}}
 public static int integer(Object o){if(o==null)throw TaskService.invalid("数值字段不能为空");try{return new BigDecimal(o.toString().trim()).intValueExact();}catch(RuntimeException e){throw TaskService.invalid("整数值不合法");}}
 public static long number(Object o){if(o==null)throw TaskService.invalid("数值字段不能为空");try{return new BigDecimal(o.toString().trim()).longValueExact();}catch(RuntimeException e){throw TaskService.invalid("数值不合法");}}
}
