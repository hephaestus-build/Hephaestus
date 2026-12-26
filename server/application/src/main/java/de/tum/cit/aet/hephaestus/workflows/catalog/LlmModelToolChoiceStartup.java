package de.tum.cit.aet.hephaestus.workflows.catalog;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnBackgroundWork;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workflows.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

/**
 * Once a server is ready, it tests each enabled model that no finished tool-choice test has decided, one at a time, with
 * the code path of a save ({@link LlmModelToolChoiceTests}). A finished test stores its result, so a later start does
 * not test that model again. A test that does not finish leaves the model untested for the next start. Nothing runs on
 * a timer. Two replicas that start together may test a model twice, which costs two more short calls and stores the
 * same result.
 *
 * <p>A workspace's own model is tested with that workspace's connection and key, under its context, and bills it, as a
 * click on Test tool choice does. A paused workspace, or a budget or AI-choice rule that would refuse the model's calls,
 * skips the model without a call.
 */
@Component
@ConditionalOnServerRole
public class LlmModelToolChoiceStartup {

    private static final Logger log = LoggerFactory.getLogger(LlmModelToolChoiceStartup.class);
    private static final String TRIGGER = "start";

    private final LlmModelRepository modelRepository;
    private final WorkspaceLlmModelRepository workspaceModelRepository;
    private final WorkspaceLookup workspaces;
    private final LlmModelCapabilityProbe probe;
    private final LlmModelToolChoiceTests tests;

    LlmModelToolChoiceStartup(
            LlmModelRepository modelRepository,
            WorkspaceLlmModelRepository workspaceModelRepository,
            WorkspaceLookup workspaces,
            LlmModelCapabilityProbe probe,
            LlmModelToolChoiceTests tests) {
        this.modelRepository = modelRepository;
        this.workspaceModelRepository = workspaceModelRepository;
        this.workspaces = workspaces;
        this.probe = probe;
        this.tests = tests;
    }

    /**
     * Starts the pass on a virtual thread of its own, so neither readiness nor the main thread waits for a provider. Only
     * a server with the agent runtime can send a test.
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnAgentRuntime
    @ConditionalOnBackgroundWork
    static class StartConfiguration {
        @Bean
        ApplicationListener<ApplicationReadyEvent> modelToolChoiceStartup(LlmModelToolChoiceStartup startup) {
            return event -> {
                var _ = Thread.ofVirtual().name("model-tool-choice-startup").start(startup::testUntestedModels);
            };
        }
    }

    void testUntestedModels() {
        for (Long id : modelRepository.findUntestedEnabledIds()) {
            try {
                report(tests.testInstanceAfterSave(id));
            } catch (RuntimeException failure) {
                LlmModelToolChoiceTests.notFinished(failure.getClass().getName(), TRIGGER);
            }
        }
        Map<Long, WorkspaceContext> active = new HashMap<>();
        for (WorkspaceContext context : workspaces.activeContexts()) active.put(context.id(), context);
        for (var model : workspaceModelRepository.findUntestedEnabled()) {
            WorkspaceContext context = active.get(model.getWorkspaceId());
            if (context == null) {
                skipped("workspace_paused");
                continue;
            }
            WorkspaceContextHolder.setContext(context);
            try {
                String refused = probe.refusal(new LlmModelResolver.ConnectionRef(
                        UsageFundingSource.WORKSPACE, model.getConnectionId(), model.getId(), context.id()));
                if (refused != null) {
                    skipped(refused.toLowerCase(Locale.ROOT));
                    continue;
                }
                report(tests.testWorkspaceAfterSave(context, model.getId()));
            } catch (RuntimeException failure) {
                LlmModelToolChoiceTests.notFinished(failure.getClass().getName(), TRIGGER);
            } finally {
                WorkspaceContextHolder.clearContext();
            }
        }
    }

    private static void report(@Nullable ToolChoiceTestError error) {
        if (error != null) LlmModelToolChoiceTests.notFinished(error.name(), TRIGGER);
    }

    /** A rule of the workspace stops its calls, so the model is not tested: no warning, the rule works as meant. */
    private static void skipped(String reason) {
        log.atInfo()
                .addKeyValue("event.name", "llm.model.tool_choice_test.skipped")
                .addKeyValue("reason", reason)
                .log("Tool choice test skipped at start; the model stays untested");
    }
}
