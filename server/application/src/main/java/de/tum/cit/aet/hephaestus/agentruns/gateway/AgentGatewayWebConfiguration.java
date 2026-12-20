package de.tum.cit.aet.hephaestus.agentruns.gateway;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import io.micrometer.tracing.Tracer;
import java.util.List;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** The {@link SandboxRun} argument of the agent routes, where the gateway serves sandboxes. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnAgentRuntime
@Profile("!specs & !cds-training")
class AgentGatewayWebConfiguration implements WebMvcConfigurer {

    private final AgentRuns runs;
    private final AgentRunAuthority authority;
    private final Tracer tracer;

    AgentGatewayWebConfiguration(AgentRuns runs, AgentRunAuthority authority, Tracer tracer) {
        this.runs = runs;
        this.authority = authority;
        this.tracer = tracer;
    }

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(new SandboxRunArgumentResolver(runs, authority, tracer));
    }
}
