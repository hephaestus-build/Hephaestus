package de.tum.cit.aet.hephaestus.accounts.privacy.consent;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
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
}
