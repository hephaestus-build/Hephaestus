package de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.DiscussionRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.Approval;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.ApprovalRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.GitLabDeletedItem;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.GitLabDeletedItems;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.Project;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabOrganizationLinkService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission.ProjectRead;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.DeletedIssues;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueProof;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.ProvenDeletions;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.StoredIssue;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/** Erases the issues and merge requests that GitLab says do not exist. */
@Component
@Slf4j
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
public class GitLabDeletedIssues {
    /**
     * A GitLab replica that is behind neither lists a new item nor finds it. A deletion is final, so an issue, a
     * merge request or a note that is newer than this waits for a later pass.
     */
    public static final Duration REPLICA_LAG = Duration.ofMinutes(10);

    private final GitLabCalls gitlab;
    private final GitLabSyncProperties properties;
    private final GitLabIssueRepository issues;
    private final MergeRequestRepository mergeRequests;
    private final ApprovalRepository approvals;
    private final DiscussionRepository discussions;
    private final GitLabDeletedItems deletedItems;
    private final ApplicationEventPublisher events;
    private final GitLabProjectAdmission admission;
    private final GitLabOrganizationLinkService organizationLinks;
    private final Clock clock;

    /**
     * @param read of the complete list
     * @param listed every number in the list
     */
    public ProvenDeletions eraseIssues(ProjectRead read, Project project, Set<Integer> listed, BooleanSupplier stops) {
        var found = DeletedIssues.find(
                project.getId(),
                issues.findToProve(project.getId()),
                listed,
                answers(read, project, GitLabDeletedItem.Kind.ISSUE),
                stops);
        return erase(read, project, GitLabDeletedItem.Kind.ISSUE, found);
    }

    /** As {@link #eraseIssues}, for the merge requests with their reviews and comments. */
    public ProvenDeletions eraseMergeRequests(
            ProjectRead read, Project project, Set<Integer> listed, BooleanSupplier stops) {
        var found = DeletedIssues.find(
                project.getId(),
                mergeRequests.findToProve(project.getId()),
                listed,
                answers(read, project, GitLabDeletedItem.Kind.MERGE_REQUEST),
                stops);
        return erase(read, project, GitLabDeletedItem.Kind.MERGE_REQUEST, found);
    }

    private Answers answers(ProjectRead read, Project project, GitLabDeletedItem.Kind kind) {
        var access = gitlab.ofWorkspace(
                read.connection().workspaceId(), read.connection().fencingToken());
        return new Answers(
                access,
                access.graphQl(properties.graphqlTimeout()),
                properties.graphqlTimeout(),
                read.nativeId(),
                project.getPathWithNamespace(),
                kind == GitLabDeletedItem.Kind.ISSUE ? Kind.ISSUE : Kind.MERGE_REQUEST,
                clock.instant().minus(REPLICA_LAG));
    }

    private ProvenDeletions erase(
            ProjectRead read, Project project, GitLabDeletedItem.Kind kind, ProvenDeletions found) {
        long workspaceId = read.connection().workspaceId();
        if (found.issues().isEmpty()) return found;
        boolean erased = admission
                .write(read, () -> {
                    if (!organizationLinks.mayWriteRepository(workspaceId, project)) return null;
                    eraseAll(ProcessingContext.forSync(workspaceId, project).event(), project, kind, found);
                    return true;
                })
                .isPresent();
        return erased ? found : new ProvenDeletions(List.of(), false);
    }

    /** Remembers the ids first, so that no later delivery stores one of the items again. */
    private void eraseAll(EventContext context, Project project, GitLabDeletedItem.Kind kind, ProvenDeletions found) {
        deletedItems.add(
                project.getId(),
                kind,
                found.issues().stream().map(StoredIssue::nativeId).toList());
        // Two workspaces can erase the same items at once, so both take them in one order.
        found.issues().stream().map(StoredIssue::id).sorted().forEach(id -> {
            if (kind == GitLabDeletedItem.Kind.ISSUE) eraseIssue(id, context);
            else eraseMergeRequest(id, context);
        });
        log.info(
                "Erased items that no longer exist: projectId={}, count={}",
                project.getId(),
                found.issues().size());
    }

    // The listeners read the row as it was, so it goes after them. The database removes what belongs to the row.

    private void eraseIssue(long id, EventContext context) {
        if (!issues.existsById(id)) return;
        events.publishEvent(new ScmDomainEvent.IssueDeleted(id, context));
        issues.releaseChildren(id);
        issues.deleteById(id);
    }

    private void eraseMergeRequest(long id, EventContext context) {
        if (!mergeRequests.existsById(id)) return;
        events.publishEvent(new ScmDomainEvent.PullRequestDeleted(id, context));
        Stream.concat(
                        approvals.findByMergeRequest_Id(id).stream().map(Approval::getId),
                        discussions.findIds(id).stream())
                .sorted()
                .forEach(review -> events.publishEvent(new ScmDomainEvent.ReviewDeleted(review, id, context)));
        mergeRequests.deleteById(id);
    }

    @RequiredArgsConstructor
    private enum Kind {
        /** Planner is the lowest role that may read every confidential issue of a project. */
        ISSUE("GetIssueExistence", "gid://gitlab/Issue/", 15),
        /** A project can show its merge requests only to its members. That starts at Reporter. */
        MERGE_REQUEST("GetMergeRequestExistence", "gid://gitlab/MergeRequest/", 20);

        private final String document;
        private final String idPrefix;
        private final int roleThatSeesAll;
    }

    private record Answers(
            GitLabCalls.Access access,
            HttpGraphQlClient graphQl,
            Duration longest,
            long nativeId,
            String path,
            Kind kind,
            Instant settled)
            implements IssueProof {

        /**
         * GitLab hides an issue of these types only if its author is banned or if it is confidential. It also hides an epic
         * or a requirement that the project has no license or setting for, and a new version can hide more types.
         */
        private static final Set<String> SHOWN_TYPES = Set.of("issue", "incident", "task");

        /** Each state of a person whose work GitLab shows. */
        private static final Set<String> SHOWN_AUTHORS =
                Set.of("active", "blocked", "ldap_blocked", "blocked_pending_approval", "deactivated");

        @JsonIgnoreProperties(ignoreUnknown = true)
        private record Shown(
                @Nullable Long id,

                @JsonProperty("path_with_namespace") @Nullable
                String path,

                @JsonProperty("issues_access_level") @Nullable
                String issues,

                @JsonProperty("merge_requests_access_level") @Nullable
                String mergeRequests,

                @Nullable Permissions permissions) {}

        @JsonIgnoreProperties(ignoreUnknown = true)
        private record Permissions(
                @JsonProperty("project_access") @Nullable Role project,
                @JsonProperty("group_access") @Nullable Role group) {
            boolean reach(int needed) {
                return Stream.of(project, group).filter(Objects::nonNull).anyMatch(role -> role.level() >= needed);
            }
        }

        @JsonIgnoreProperties(ignoreUnknown = true)
        private record Role(@JsonProperty("access_level") int level) {}

        @JsonIgnoreProperties(ignoreUnknown = true)
        private record Token(@Nullable List<String> scopes) {}

        @Override
        public boolean showsRepository() {
            try {
                var shown = access.read(longest, Shown.class, "/projects/{project}", nativeId)
                        .getBody();
                if (shown == null) return false;
                var feature = kind == Kind.ISSUE ? shown.issues() : shown.mergeRequests();
                return Objects.equals(shown.id(), nativeId)
                        && path.equalsIgnoreCase(shown.path())
                        && ("enabled".equals(feature) || "private".equals(feature))
                        && shown.permissions() != null
                        && shown.permissions().reach(kind.roleThatSeesAll)
                        && hasTheScopeForAll();
            } catch (WebClientResponseException refusal) {
                return hidden(refusal);
            }
        }

        /**
         * A token with fine-grained permissions can lack the one for an item. GitLab then answers as if the item did not
         * exist, without an error. Such a token does not have this scope.
         */
        private boolean hasTheScopeForAll() {
            var token = access.read(longest, Token.class, "/personal_access_tokens/self")
                    .getBody();
            return token != null && token.scopes() != null && token.scopes().contains("api");
        }

        /**
         * GitLab hides the work of a banned person as if it did not exist, and a ban can end. So the same answer must
         * show the author without one. The project must also count nothing with the number: GitLab
         * counts most of what it hides, and the stored type can be older than the one in GitLab. It asks by ID, because the
         * REST API also answers 404 for an issue of some types.
         *
         * <p>The time of the last write counts, not the creation in GitLab: an imported item can be older there.
         */
        @Override
        public boolean isGone(StoredIssue item) {
            if (item.authorNativeId() == null) return false;
            if (item.writtenAt() != null && item.writtenAt().isAfter(settled)) return false;
            if (kind == Kind.ISSUE && !hasAShownType(item)) return false;
            var answer = ScmGraphQlRead.execute(graphQl.documentName(kind.document)
                    .variable("item", kind.idPrefix + item.nativeId())
                    .variable("project", path)
                    .variable("number", String.valueOf(item.number()))
                    .variable("author", "gid://gitlab/User/" + item.authorNativeId()));
            if (answer == null || !answer.isValid() || !answer.getErrors().isEmpty())
                throw new IllegalStateException("GitLab did not say whether an item exists");
            return answer.field("item").getValue() == null
                    && ("gid://gitlab/Project/" + nativeId)
                            .equals(answer.field("project.id").getValue())
                    && Integer.valueOf(0)
                            .equals(answer.field("project.withNumber.count").getValue())
                    && answer.field("author.state").getValue() instanceof String state
                    && SHOWN_AUTHORS.contains(state);
        }

        private static boolean hasAShownType(StoredIssue item) {
            return item.type() != null && SHOWN_TYPES.contains(item.type().toLowerCase(Locale.ROOT));
        }

        /** A read that the tool refuses for the item says nothing. Every other failure is no answer. */
        private static boolean hidden(WebClientResponseException refusal) {
            return switch (replyOf(refusal)) {
                case ProviderReply.NotFound(), ProviderReply.Forbidden() -> false;
                default -> throw refusal;
            };
        }

        private static ProviderReply replyOf(WebClientResponseException refusal) {
            return ProviderReply.classify(ProviderReply.signalOf(refusal), Instant.now());
        }
    }
}
