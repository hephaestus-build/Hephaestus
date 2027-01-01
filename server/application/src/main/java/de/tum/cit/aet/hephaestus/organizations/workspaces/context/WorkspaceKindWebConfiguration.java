package de.tum.cit.aet.hephaestus.organizations.workspaces.context;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Keeps the owner of a personal space to the routes that serve a personal space. */
@Configuration
@ConditionalOnServerRole
class WorkspaceKindWebConfiguration implements WebMvcConfigurer {

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new WorkspaceKindInterceptor());
    }
}
