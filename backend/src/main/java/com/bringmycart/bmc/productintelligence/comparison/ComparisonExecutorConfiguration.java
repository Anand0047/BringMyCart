package com.bringmycart.bmc.productintelligence.comparison;

import java.util.concurrent.ThreadPoolExecutor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
public class ComparisonExecutorConfiguration {
    @Bean(name = "comparisonOrchestrator") ThreadPoolTaskExecutor comparisonOrchestrator() { return executor("compare-coordinator-", 1, 8); }
    @Bean(name = "comparisonProviderExecutor") ThreadPoolTaskExecutor comparisonProviderExecutor() { return executor("compare-provider-", 4, 24); }
    private ThreadPoolTaskExecutor executor(String prefix, int workers, int queue) {
        var executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(workers); executor.setMaxPoolSize(workers); executor.setQueueCapacity(queue);
        executor.setThreadNamePrefix(prefix); executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        return executor;
    }
}
