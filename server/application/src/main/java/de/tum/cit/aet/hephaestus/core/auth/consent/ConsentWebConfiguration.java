package de.tum.cit.aet.hephaestus.core.auth.consent;

import de.tum.cit.aet.hephaestus.core.auth.spi.ConsentGate;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@ConditionalOnServerRole
@Profile("!test")
class ConsentWebConfiguration implements WebMvcConfigurer {

    private final ConsentGateInterceptor interceptor;

    ConsentWebConfiguration(ConsentGateInterceptor interceptor) {
        this.interceptor = interceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(interceptor);
    }

    /** The gate's rule for a caller that decides before the interceptor runs, under the same profile as the gate. */
    @Bean
    ConsentGate consentGate(ConsentService service) {
        return service::hasCompletedCurrentNotice;
    }
}
