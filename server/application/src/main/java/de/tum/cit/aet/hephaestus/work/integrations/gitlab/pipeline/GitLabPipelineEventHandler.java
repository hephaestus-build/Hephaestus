package de.tum.cit.aet.hephaestus.work.integrations.gitlab.pipeline;

import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabWebhookContextResolver;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pipeline.dto.GitLabPipelineEventDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabHeadPipeline;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabMergeRequestHead;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabEventHandling;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission.ProjectRead;
import java.time.Instant;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabPipelineEventHandler extends GitLabEventHandling<GitLabPipelineEventDTO> {

    private static final String STEP = "gitlab.pipeline.event";
    private final GitLabCalls gitlab;
    private final GitLabWebhookContextResolver contextResolver;
    private final MergeRequestRepository mergeRequests;
    private final ItemIndexService items;
    private final TransactionTemplate transactionTemplate;

    GitLabPipelineEventHandler(
            GitLabCalls gitlab,
            GitLabWebhookContextResolver contextResolver,
            MergeRequestRepository mergeRequests,
            ItemIndexService items,
            TransactionTemplate transactionTemplate) {
        this.gitlab = gitlab;
        this.contextResolver = contextResolver;
        this.mergeRequests = mergeRequests;
        this.items = items;
        this.transactionTemplate = transactionTemplate;
    }

    @Override
    public String tool() {
        return "gitlab";
    }

    @Override
    public String eventName() {
        return "pipeline";
    }

    @Override
    protected Class<GitLabPipelineEventDTO> payloadType() {
        return GitLabPipelineEventDTO.class;
    }

    @Override
    protected void handlePayload(Event delivery, GitLabPipelineEventDTO event, EventSteps attempt) {
        handle(event, attempt);
    }

    private record Target(ProcessingContext context, ProjectRead read) {}

    void handle(GitLabPipelineEventDTO event, EventSteps attempt) {
        var named = event.mergeRequest();
        var project = event.project();
        var pipeline = event.objectAttributes();
        if (named == null
                || named.id() <= 0
                || named.iid() <= 0
                || project == null
                || project.id() == null
                || project.pathWithNamespace() == null
                || pipeline == null
                || pipeline.id() <= 0
                || pipeline.sha() == null
                || pipeline.status() == null
                || attempt.completed(STEP)) return;
        var state = pipeline.status();
        var sha = pipeline.sha();
        var target = transactionTemplate.execute(status -> {
            var context = contextResolver
                    .contextFor(project.pathWithNamespace(), state, "pipeline")
                    .orElse(null);
            if (context == null) return null;
            return contextResolver
                    .capture(context)
                    .filter(read -> read.nativeId() == project.id())
                    .map(read -> new Target(context, read))
                    .orElse(null);
        });
        if (target == null) return;
        var connection = target.read().connection();
        var access = gitlab.ofWorkspace(connection.workspaceId(), connection.fencingToken());
        if (!ScmOrigin.same(connection.serverUrl(), access.serverUrl())) return;
        Instant requestedAt = Instant.now();
        var selected = GitLabMergeRequestHead.read(access, project.id(), named.id(), named.iid())
                .flatMap(head -> head.pipelineFor(sha))
                .filter(run -> run.id() == pipeline.id())
                .orElse(null);
        if (selected == null) return;
        var observation =
                GitLabHeadPipeline.current(access, project.pathWithNamespace(), named.id(), named.iid(), selected);
        if (observation == null) return;
        transactionTemplate.executeWithoutResult(status -> {
            if (!attempt.claim(STEP) || !contextResolver.mayStillWrite(target.context(), target.read())) return;
            mergeRequests
                    .lock(target.context().project().getId(), named.iid())
                    .filter(mr ->
                            mr.getNativeId() == named.id() && selected.sha().equals(mr.getHeadSha()))
                    .filter(mr -> observation.observeOn(mr, requestedAt))
                    .ifPresent(mr -> {
                        mergeRequests.flush();
                        items.refresh(mr.itemKind(), List.of(mr.getId()));
                    });
        });
    }
}
