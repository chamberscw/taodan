package com.loomai.control.identity;

import org.jooq.ExecuteListenerProvider;
import org.jooq.impl.DefaultExecuteListenerProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class TenantGuardConfig {
    @Bean
    public ExecuteListenerProvider tenantGuardListenerProvider(TenantGuardListener listener) {
        return new DefaultExecuteListenerProvider(listener);
    }
}
