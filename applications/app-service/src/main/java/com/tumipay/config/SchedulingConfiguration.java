package com.tumipay.config;

import com.tumipay.scheduler.WorkerFailureHandler;
import org.springframework.boot.task.ThreadPoolTaskSchedulerCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class SchedulingConfiguration {

  @Bean
  ThreadPoolTaskSchedulerCustomizer workerFailureHandling() {
    return scheduler -> scheduler.setErrorHandler(new WorkerFailureHandler());
  }
}
