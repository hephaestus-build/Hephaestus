package de.tum.cit.aet.hephaestus.ai.budgets;

import de.tum.cit.aet.hephaestus.ai.models.LlmConnectionService;
import de.tum.cit.aet.hephaestus.ai.models.LlmModel;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelCapabilitiesDTO;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelResolver;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelService;
import de.tum.cit.aet.hephaestus.ai.models.LlmProbeTarget;
import de.tum.cit.aet.hephaestus.ai.models.ToolChoiceTestError;
import de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmModel;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmModelService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextExecutor;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Tests a model's forced tool choice ({@link LlmModelCapabilityProbe}) and stores a finished result. The Test tool
 * choice button and a save share it. It opens no transaction: the probe's calls run outside
 * one, and only the reads and the stored result use the services' own.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class LlmModelToolChoiceTests {

    private static final Logger log = LoggerFactory.getLogger(LlmModelToolChoiceTests.class);

    private final LlmModelService instanceModels;
    private final WorkspaceLlmModelService workspaceModels;
    private final LlmModelCapabilityProbe probe;
    private final SystemSecrets secrets;

    /** The button: tests the instance model, and refuses a result for a connection that changed meanwhile. */
    public LlmModelCapabilitiesDTO testInstance(long id) {
        return test(instanceModels.get(id), true);
    }

    /** The button: tests the workspace's own model with its own connection, and bills the workspace. */
    public LlmModelCapabilitiesDTO testWorkspace(WorkspaceContext context, long id) {
        return test(context, workspaceModels.get(context, id), true);
    }

    /**
     * After a save: tests the instance model unless its protocol never forces a tool. The save has committed, so a test
     * that does not finish never fails it.
     *
     * @return why the test did not finish, or {@code null} when it finished or did not apply
     */
    public @Nullable ToolChoiceTestError testInstanceAfterSave(long id) {
        try {
            LlmModel model = instanceModels.get(id);
            if (!model.getConnection().getApiProtocol().requiresToolChoiceTest()) return null;
            return test(model, false).error();
        } catch (InvalidInputException | EntityNotFoundException changed) {
            // Another save changed or removed the model during the test; that save tests it again.
            return ToolChoiceTestError.PROBE_UNAVAILABLE;
        }
    }

    /** As {@link #testInstanceAfterSave}, for a model of the workspace's own provider. */
    public @Nullable ToolChoiceTestError testWorkspaceAfterSave(WorkspaceContext context, long id) {
        try {
            WorkspaceLlmModel model = workspaceModels.get(context, id);
            if (!model.getConnection().getApiProtocol().requiresToolChoiceTest()) return null;
            return test(context, model, false).error();
        } catch (InvalidInputException | EntityNotFoundException changed) {
            return ToolChoiceTestError.PROBE_UNAVAILABLE;
        }
    }

    /**
     * After a new key on an instance connection: tests its models again on a thread of its own, one at a time, so the
     * save does not wait for every provider answer.
     */
    @EventListener
    public void retestInstanceConnection(LlmConnectionService.KeyReplaced change) {
        long connectionId = change.connectionId();
        List<Long> ids = instanceModels.idsOnConnection(connectionId);
        var _ = Thread.ofVirtual()
                .name("model-tool-choice-connection")
                .start(OrganizationJobs.capture(() -> retest(ids, this::testInstanceAfterSave)));
    }

    /**
     * As {@link #retestInstanceConnection}, for the workspace's own connection. The thread runs under the given context,
     * the one that scopes its queries, not under whatever context the calling thread holds.
     */
    public void retestWorkspaceConnection(WorkspaceContext context, long connectionId) {
        List<Long> ids = workspaceModels.idsOnConnection(context, connectionId);
        var _ = Thread.ofVirtual().name("model-tool-choice-connection").start(WorkspaceContextExecutor.wrap(() -> {
            WorkspaceContextHolder.setContext(context);
            retest(ids, id -> testWorkspaceAfterSave(context, id));
        }));
    }

    private interface SavedModelTest {
        @Nullable
        ToolChoiceTestError run(long id);
    }

    private static void retest(List<Long> ids, SavedModelTest test) {
        for (Long id : ids) {
            try {
                ToolChoiceTestError error = test.run(id);
                if (error != null) notFinished(error.name(), "connection_key");
            } catch (RuntimeException failure) {
                notFinished(failure.getClass().getName(), "connection_key");
            }
        }
    }

    /** The one line of a test that a save ran and that did not finish. It names the class, never an answer. */
    static void notFinished(String errorType, String trigger) {
        log.atWarn()
                .addKeyValue("event.name", "llm.model.tool_choice_test.not_finished")
                .addKeyValue("error.type", errorType)
                .addKeyValue("trigger", trigger)
                .log("Tool choice test did not finish; the model keeps its earlier result");
    }

    /** @param byAdmin whether an admin asked for this test, whose result then gets its own audit row */
    private LlmModelCapabilitiesDTO test(LlmModel model, boolean byAdmin) {
        var connection = model.getConnection();
        var target = new LlmProbeTarget(
                connection.getBaseUrl(),
                connection.getAuthMode(),
                connection.apiKey(secrets),
                connection.getApiProtocol());
        var result = probe.probe(
                new LlmModelResolver.ConnectionRef(
                        UsageFundingSource.INSTANCE, connection.getId(), model.getId(), null),
                target,
                model.getUpstreamModelId());
        if (byAdmin) instanceModels.recordCapability(model.getId(), model.getUpstreamModelId(), target, result);
        else instanceModels.recordServerTestResult(model.getId(), model.getUpstreamModelId(), target, result);
        return result;
    }

    /** @param byAdmin whether an admin asked for this test, whose result then gets its own audit row */
    private LlmModelCapabilitiesDTO test(WorkspaceContext context, WorkspaceLlmModel model, boolean byAdmin) {
        var connection = model.getConnection();
        var target = new LlmProbeTarget(
                connection.getBaseUrl(),
                connection.getAuthMode(),
                connection.apiKey(secrets),
                connection.getApiProtocol());
        var result = probe.probe(
                new LlmModelResolver.ConnectionRef(
                        UsageFundingSource.WORKSPACE, connection.getId(), model.getId(), context.id()),
                target,
                model.getUpstreamModelId());
        if (byAdmin)
            workspaceModels.recordCapability(context, model.getId(), model.getUpstreamModelId(), target, result);
        else workspaceModels.recordServerTestResult(context, model.getId(), model.getUpstreamModelId(), target, result);
        return result;
    }
}
