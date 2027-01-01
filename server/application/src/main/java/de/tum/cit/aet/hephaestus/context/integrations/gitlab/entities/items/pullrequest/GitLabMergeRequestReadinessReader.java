package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest;

import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadPipelineDetails;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.BaseGitLabProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabUserLookup;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Service;

/**
 * Reads one merge request's merge readiness from GitLab: its head, merge status, head pipeline, reviewers and
 * approvers. A webhook stores what it carries and none of these, so the message handler reads them after the event,
 * outside its transaction, and the readiness bean applies them only while they still describe the stored head
 * ({@link GitLabMergeRequestReadiness#applyReadiness}). The paired diff refs are also read for a pending
 * occasion.
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabMergeRequestReadinessReader {

    private static final Logger log = LoggerFactory.getLogger(GitLabMergeRequestReadinessReader.class);

    static final String DOCUMENT = "GetMergeRequestReadiness";
    private static final String MERGE_REQUEST = "project.mergeRequest";

    private final GitLabGraphQlClientProvider graphQlClientProvider;
    private final GitLabGraphQlResponseHandler responseHandler;
    private final GitLabSyncProperties gitLabProperties;
    private final GitLabApprovalClient approvalClient;

    public GitLabMergeRequestReadinessReader(
            GitLabGraphQlClientProvider graphQlClientProvider,
            GitLabGraphQlResponseHandler responseHandler,
            GitLabSyncProperties gitLabProperties,
            GitLabApprovalClient approvalClient) {
        this.graphQlClientProvider = graphQlClientProvider;
        this.responseHandler = responseHandler;
        this.gitLabProperties = gitLabProperties;
        this.approvalClient = approvalClient;
    }

    /**
     * What GitLab said about one merge request. Each field GitLab failed to give is {@code null}, or
     * {@link GitLabHeadPipeline#NOT_CAPTURED}, never a value: an approver list that failed to load is not an empty
     * one. A reviewer or approver list longer than one page is not read here and is {@code null} as well.
     *
     * @param projectNativeId the project GitLab resolved the path to, which must be the stored repository
     * @param state GitLab's {@code MergeRequestState}, such as {@code opened}
     */
    public record Facts(
            long projectNativeId,
            long mergeRequestNativeId,
            String state,
            Instant updatedAt,
            String headSha,
            @Nullable Boolean mergeable,
            @Nullable String detailedMergeStatus,
            @Nullable Boolean approved,
            GitLabHeadPipeline headPipeline,
            @Nullable List<GitLabMergeRequestProcessor.SyncReviewerData> reviewers,
            @Nullable List<GitLabUserLookup> approvers,
            Merge merge,
            GitLabApprovalClient.@Nullable Snapshot approvalRows,
            @Nullable DiffRefs diffRefs) {
        public Facts(
                long projectNativeId,
                long mergeRequestNativeId,
                String state,
                Instant updatedAt,
                String headSha,
                @Nullable Boolean mergeable,
                @Nullable String detailedMergeStatus,
                @Nullable Boolean approved,
                GitLabHeadPipeline headPipeline,
                @Nullable List<GitLabMergeRequestProcessor.SyncReviewerData> reviewers,
                @Nullable List<GitLabUserLookup> approvers,
                Merge merge,
                GitLabApprovalClient.@Nullable Snapshot approvalRows) {
            this(
                    projectNativeId,
                    mergeRequestNativeId,
                    state,
                    updatedAt,
                    headSha,
                    mergeable,
                    detailedMergeStatus,
                    approved,
                    headPipeline,
                    reviewers,
                    approvers,
                    merge,
                    approvalRows,
                    null);
        }

        Facts withApprovalRows(GitLabApprovalClient.@Nullable Snapshot rows) {
            return new Facts(
                    projectNativeId,
                    mergeRequestNativeId,
                    state,
                    updatedAt,
                    headSha,
                    mergeable,
                    detailedMergeStatus,
                    approved,
                    headPipeline,
                    reviewers,
                    approvers,
                    merge,
                    rows,
                    diffRefs);
        }

        Facts withHeadPipeline(GitLabHeadPipeline pipeline) {
            return new Facts(
                    projectNativeId,
                    mergeRequestNativeId,
                    state,
                    updatedAt,
                    headSha,
                    mergeable,
                    detailedMergeStatus,
                    approved,
                    pipeline,
                    reviewers,
                    approvers,
                    merge,
                    approvalRows,
                    diffRefs);
        }
    }

    /** The immutable head and base from one GitLab diff version. */
    public record DiffRefs(
            String head, String base, @Nullable String targetBranch) {
        public DiffRefs(String head, String base) {
            this(head, base, null);
        }
    }

    /**
     * What GitLab says about a merged merge request's merge: who merged it, when, and the commit it left. Each is
     * {@code null} where GitLab named none or failed to give it — a fast-forward merge can leave no merge commit, and a
     * missing merger is never someone else, such as the author or whoever sent the webhook.
     *
     * @see <a href="https://docs.gitlab.com/api/merge_requests/#retrieve-a-merge-request">GitLab merge request
     *     fields</a>
     */
    public record Merge(
            @Nullable GitLabUserLookup user,
            @Nullable Instant mergedAt,
            @Nullable String commitSha) {
        public static final Merge UNKNOWN = new Merge(null, null, null);
    }

    /**
     * Reads merge request {@code iid} of {@code projectPath} with the scope's connection.
     *
     * @return what GitLab said, or {@code null} when the read failed or GitLab did not name the merge request, its
     *     project, head and version: then nothing is known
     */
    public @Nullable Facts read(Long scopeId, String projectPath, int iid) {
        return read(scopeId, projectPath, iid, true);
    }

    /** Reads one merge request without the extra terminal approval lookup. */
    @Nullable
    public Facts readForDiffBase(long scopeId, String projectPath, int iid) {
        return read(scopeId, projectPath, iid, false);
    }

    private @Nullable Facts read(Long scopeId, String projectPath, int iid, boolean readApprovalRows) {
        String context = sanitizeForLog(projectPath) + "!" + iid;
        HttpGraphQlClient client;
        try {
            client = graphQlClientProvider.forScope(scopeId, gitLabProperties.graphqlTimeout());
        } catch (RuntimeException e) {
            log.warn(
                    "Skipped merge request readiness read: context={}, reason={}",
                    context,
                    e.getClass().getSimpleName());
            return null;
        }
        try {
            ClientGraphQlResponse response = ScmGraphQlRead.execute(client.documentName(DOCUMENT)
                    .variable("fullPath", projectPath)
                    .variable("iid", String.valueOf(iid)));
            var handled = responseHandler.handle(response, "merge request readiness for " + context, log);
            if (handled.action() == GitLabGraphQlResponseHandler.HandleResult.Action.ABORT) {
                return null;
            }
            Facts facts = decode(Objects.requireNonNull(response));
            if (facts != null) facts = withAllJobs(client, projectPath, iid, response, facts);
            if (facts == null) {
                log.warn("GitLab did not describe the merge request whole: context={}", context);
            }
            if (readApprovalRows
                    && facts != null
                    && "merged".equalsIgnoreCase(facts.state())
                    && facts.approvers() != null
                    && !GitLabMergeRequestReadiness.isSettling(facts.detailedMergeStatus())) {
                facts = facts.withApprovalRows(approvalClient.read(scopeId, facts.projectNativeId(), iid));
            }
            return facts;
        } catch (RuntimeException e) {
            log.warn(
                    "Could not read merge request readiness: context={}, reason={}",
                    context,
                    e.getClass().getSimpleName());
            return null;
        }
    }

    /** Adds the later pages of jobs. If a page is missing, the list stays incomplete. */
    private static Facts withAllJobs(
            HttpGraphQlClient client, String projectPath, int iid, ClientGraphQlResponse first, Facts facts) {
        var pipeline = facts.headPipeline();
        var details = pipeline.details();
        String page = MERGE_REQUEST + ".workPipeline.jobs";
        if (details == null
                || details.complete()
                || !(first.field(page + ".nodes").getValue() instanceof List<?> rows)
                || rows.size() != details.jobs().size()
                || !Boolean.TRUE.equals(
                        first.field(page + ".pageInfo.hasNextPage").getValue())) return facts;
        var jobs = new ArrayList<>(details.jobs());
        var seen = new HashSet<String>();
        Object cursor = first.field(page + ".pageInfo.endCursor").getValue();
        boolean complete = false;
        while (!complete && cursor instanceof String after && seen.add(after)) {
            var response = ScmGraphQlRead.execute(client.documentName("GetMergeRequestJobs")
                    .variable("fullPath", projectPath)
                    .variable("iid", String.valueOf(iid))
                    .variable("after", after));
            if (response == null
                    || ScmGraphQlRead.refusal(response) != null
                    || !(response.field(MERGE_REQUEST + ".headPipeline").getValue() instanceof Map<?, ?> shown)
                    || !details.sha().equals(shown.get("sha"))
                    || !details.path().equals(shown.get("path"))) break;
            var next = GitLabMergeRequestFields.jobs(shown, details.sha());
            if (next == null) break;
            jobs.addAll(next.jobs());
            complete = next.complete();
            cursor = response.field(MERGE_REQUEST + ".headPipeline.jobs.pageInfo.endCursor")
                    .getValue();
        }
        return facts.withHeadPipeline(new GitLabHeadPipeline(
                pipeline.kind(),
                pipeline.status(),
                pipeline.sha(),
                new HeadPipelineDetails(details.sha(), details.path(), jobs, complete, details.testReport())));
    }

    /** The facts in a response to {@link #DOCUMENT}, or {@code null} where it does not identify the merge request. */
    @SuppressWarnings("unchecked")
    static @Nullable Facts decode(ClientGraphQlResponse response) {
        Object projectId = response.field("project.id").getValue();
        Object value = response.field(MERGE_REQUEST).getValue();
        if (!(projectId instanceof String projectGid) || !(value instanceof Map<?, ?>)) {
            return null;
        }
        Map<String, Object> node = (Map<String, Object>) value;
        String mergeRequestGid = identity(response, node, "id");
        String state = identity(response, node, "state");
        String headSha = identity(response, node, "diffHeadSha");
        Instant updatedAt = BaseGitLabProcessor.parseGitLabTimestamp(identity(response, node, "updatedAt"));
        if (mergeRequestGid == null || state == null || headSha == null || updatedAt == null) {
            return null;
        }
        long projectNativeId;
        long mergeRequestNativeId;
        try {
            projectNativeId = GitLabSyncConstants.extractNumericId(projectGid);
            mergeRequestNativeId = GitLabSyncConstants.extractNumericId(mergeRequestGid);
        } catch (IllegalArgumentException e) {
            return null;
        }
        Boolean mergeable = GitLabMergeRequestFields.failed(response, MERGE_REQUEST + ".mergeable")
                ? null
                : node.get("mergeable") instanceof Boolean known ? known : null;
        String detailedMergeStatus = GitLabMergeRequestFields.failed(response, MERGE_REQUEST + ".detailedMergeStatus")
                ? null
                : node.get("detailedMergeStatus") instanceof String status ? status : null;
        return new Facts(
                projectNativeId,
                mergeRequestNativeId,
                state,
                updatedAt,
                headSha,
                mergeable,
                detailedMergeStatus,
                GitLabMergeRequestFields.approved(response, MERGE_REQUEST, node),
                GitLabMergeRequestFields.headPipeline(response, MERGE_REQUEST, node),
                GitLabMergeRequestFields.wholePage(
                        response, MERGE_REQUEST, node, "reviewers", GitLabMergeRequestFields::reviewer),
                GitLabMergeRequestFields.wholePage(response, MERGE_REQUEST, node, "approvedBy", GitLabUserLookup::from),
                merge(response, node),
                null,
                GitLabMergeRequestFields.diffRefs(response, MERGE_REQUEST, node, headSha));
    }

    /** The merge's facts, each read without an error or left unknown. */
    @SuppressWarnings("unchecked")
    private static Merge merge(ClientGraphQlResponse response, Map<String, Object> node) {
        GitLabUserLookup user = null;
        if (!GitLabMergeRequestFields.failed(response, MERGE_REQUEST + ".mergeUser")
                && node.get("mergeUser") instanceof Map<?, ?> mergeUser
                && mergeUser.get("id") instanceof String) {
            user = GitLabUserLookup.from((Map<String, Object>) mergeUser);
        }
        Instant mergedAt = GitLabMergeRequestFields.failed(response, MERGE_REQUEST + ".mergedAt")
                ? null
                : BaseGitLabProcessor.parseGitLabTimestamp(node.get("mergedAt") instanceof String text ? text : null);
        String commitSha = GitLabMergeRequestFields.failed(response, MERGE_REQUEST + ".mergeCommitSha")
                ? null
                : node.get("mergeCommitSha") instanceof String text && !text.isBlank() ? text : null;
        return new Merge(user, mergedAt, commitSha);
    }

    /** A field the facts are identified by: present, a non-blank string, and read without an error. */
    private static @Nullable String identity(ClientGraphQlResponse response, Map<String, Object> node, String field) {
        if (GitLabMergeRequestFields.failed(response, MERGE_REQUEST + "." + field)) {
            return null;
        }
        return node.get(field) instanceof String text && !text.isBlank() ? text : null;
    }
}
