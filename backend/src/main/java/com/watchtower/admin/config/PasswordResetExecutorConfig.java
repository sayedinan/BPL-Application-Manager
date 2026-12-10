package com.watchtower.admin.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.task.ThreadPoolTaskExecutorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/** A small bounded pool for forgot-password work, so a flood of requests cannot starve other async work. */
@Configuration
public class PasswordResetExecutorConfig {

    private static final Logger log = LoggerFactory.getLogger(PasswordResetExecutorConfig.class);

    @Bean(name = "passwordResetExecutor")
    public ThreadPoolTaskExecutor passwordResetExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("password-reset-");
        // Full: drop the work. The log line names no input.
        executor.setRejectedExecutionHandler((task, pool) -> log.warn("Password reset queue is full; request dropped"));
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        return executor;
    }

    /**
     * Boot's own default executor backs off once any other Executor bean exists, which would make the pool
     * above the default for every other {@code @Async}. This keeps the default as it was.
     */
    @Primary
    @Bean(name = {"applicationTaskExecutor", "taskExecutor"})
    public ThreadPoolTaskExecutor applicationTaskExecutor(ThreadPoolTaskExecutorBuilder builder) {
        return builder.build();
    }
}
