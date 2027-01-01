package de.tum.cit.aet.hephaestus.context.sync.inbox;

import de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks.ingress.GitHubSubjectParser;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabSubjectParser;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress.OutlineSubjectParser;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhooks.ingress.SlackSubjectParser;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.time.Clock;
import java.util.List;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** The tracing and the message meters of a consumer, for tests that read neither. */
public final class EventTraceContexts {

    private EventTraceContexts() {}

    public static EventTraceContext none() {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        return new EventTraceContext(
                beans.getBeanProvider(Tracer.class),
                beans.getBeanProvider(Propagator.class),
                EventTraceContexts.subjects());
    }

    static ProviderEventSubjects subjects() {
        return new ProviderEventSubjects(List.of(
                new GitHubSubjectParser(),
                new GitLabSubjectParser(),
                new SlackSubjectParser(),
                new OutlineSubjectParser()));
    }

    public static ProviderEventMetrics messageMeters() {
        return new ProviderEventMetrics(new SimpleMeterRegistry(), Clock.systemUTC(), EventTraceContexts.subjects());
    }
}
