package de.tum.cit.aet.hephaestus.platform.web;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** The addresses of work, people and tools answer only what they were asked. */
@Configuration
@ConditionalOnServerRole
class UnknownFilterWebConfiguration implements WebMvcConfigurer {
    private static final String WORKSPACE = ApiPath.PREFIX + "/workspaces/*";

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new UnknownFilterInterceptor())
                .addPathPatterns(WORKSPACE + "/work/**", WORKSPACE + "/people/**", WORKSPACE + "/tools");
    }
}
