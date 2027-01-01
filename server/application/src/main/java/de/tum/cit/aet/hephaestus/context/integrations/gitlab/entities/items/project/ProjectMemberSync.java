package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project;

import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants.MAX_PAGINATION_PAGES;
import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants.adaptPageSize;
import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants.extractNumericId;
import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.ReaderListing;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.actors.GitLabUserService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.BaseGitLabProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql.GitLabPageInfo;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.MemberOrigin;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectWriteAccess;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunLostException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ProofReason;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Reads the members of a project, and stores them with their origin and level once GitLab listed all of them. */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class ProjectMemberSync {

    private static final Logger log = LoggerFactory.getLogger(ProjectMemberSync.class);
    private static final String GET_PROJECT_MEMBERS_DOCUMENT = "GetProjectMembers";
    private static final int LARGE_PAGE_SIZE = 100;

    /** Everyone with access to the project, its own members and those it inherits: GitLab's default relations. */
    private static final List<String> EFFECTIVE_RELATIONS = List.of("DIRECT", "INHERITED");

    /** {@link #EFFECTIVE_RELATIONS} and the members of every group invited to the project or to a group above it. */
    private static final List<String> READER_RELATIONS =
            List.of("DIRECT", "INHERITED", "INVITED_GROUPS", "SHARED_INTO_ANCESTORS");

    /** GitLab's message for a field that the credential may not read, which comes without an error code. */
    private static final String RESOURCE_ACCESS_ERROR =
            "The resource that you are attempting to access does not exist or you don't have permission to perform this"
                    + " action";

    /** Reporter, Developer, Maintainer and Owner. A guest or a planner sees the project and not its code. */
    private static final Set<Integer> LEVELS_READING_WORK = Set.of(20, 30, 40, 50);

    private final ProjectMemberRepository projectMembers;
    private final ProjectObservationStore observations;
    private final GitLabGraphQlClientProvider graphQlClientProvider;
    private final GitLabGraphQlResponseHandler responseHandler;
    private final GitLabUserService userService;
    private final GitLabSyncProperties gitLabProperties;
    private final TransactionTemplate transactionTemplate;
    private final GitLabProjectWriteAccess writeAccess;
    private final GitLabProjectAdmission admission;
    private final GitLabProjectUsersClient projectUsers;

    public ProjectMemberSync(
            ProjectMemberRepository projectMembers,
            ProjectObservationStore observations,
            GitLabGraphQlClientProvider graphQlClientProvider,
            GitLabGraphQlResponseHandler responseHandler,
            GitLabUserService userService,
            GitLabSyncProperties gitLabProperties,
            TransactionTemplate transactionTemplate,
            GitLabProjectWriteAccess writeAccess,
            GitLabProjectAdmission admission,
            GitLabProjectUsersClient projectUsers) {
        this.projectMembers = projectMembers;
        this.observations = observations;
        this.graphQlClientProvider = graphQlClientProvider;
        this.responseHandler = responseHandler;
        this.userService = userService;
        this.gitLabProperties = gitLabProperties;
        this.transactionTemplate = transactionTemplate;
        this.writeAccess = writeAccess;
        this.admission = admission;
        this.projectUsers = projectUsers;
    }

    /**
     * Makes the stored members of a project equal to GitLab's list of them.
     *
     * <p>Only the workspace that {@link GitLabProjectWriteAccess} names writes them. Every page is read before anything
     * is written, outside a transaction. Only a complete list, whose pages are whole and error-free and whose entries
     * all name a user, a level and a way into the project, is applied, in one short transaction that also removes who is
     * not listed any more and records the list as proof of who may read the project. Anything less changes no member,
     * because a member can take part in the workspace through the project, and a false removal would end that. It only
     * clears the proof. A complete list during which the token was renewed changes nothing, and the next run repeats it.
     */
    public SyncResult sync(long workspaceId, Project project) {
        return admission
                .capture(workspaceId, project)
                .map(read -> sync(workspaceId, project, read))
                .orElseGet(() -> SyncResult.completed(0));
    }

    public SyncResult sync(long workspaceId, Project project, GitLabProjectAdmission.ProjectRead read) {
        String projectPath = project.getPathWithNamespace();
        long projectId = project.getId();
        String safeProjectPath = Objects.requireNonNullElse(sanitizeForLog(projectPath), "<unknown>");
        long serverId = project.getServerId();
        if (!writeAccess.mayWrite(workspaceId, project)) {
            log.warn("Skipped project members: reason=projectNotThisWorkspaces, projectPath={}", safeProjectPath);
            return SyncResult.abortedError(0);
        }

        // A change after the first page is read may be missing from the listing, so the proof dates from then.
        Instant listedFrom = Instant.now();
        Optional<ProjectMembers> listing;
        try {
            listing = listProjectMembers(workspaceId, projectPath, EFFECTIVE_RELATIONS);
        } catch (ProviderReply.ThrottleException throttle) {
            return SyncResult.abortedRateLimit(0);
        } catch (InterruptedException e) {
            log.info("Project member sync interrupted: projectPath={}", safeProjectPath);
            // Before the interrupt is restored, which would refuse the database connection.
            try {
                incomplete(projectId);
            } finally {
                Thread.currentThread().interrupt();
            }
            return SyncResult.abortedRateLimit(0);
        }

        if (listing.isEmpty()) {
            log.warn("Skipped project members: reason=incompleteListing, projectPath={}", safeProjectPath);
            return incomplete(projectId);
        }
        // A project now at this path is another project: its members prove nothing about the connected one.
        if (!Objects.equals(listing.get().projectNativeId(), read.nativeId())) {
            log.warn("Skipped project members: reason=projectChanged, projectPath={}", safeProjectPath);
            return incomplete(projectId);
        }
        Collection<ListedMember> listed = listing.get().members();
        var held = new AtomicBoolean();
        Integer synced = transactionTemplate.execute(status -> {
            // The connected project, the connection or the group link may have changed while GitLab was being read.
            held.set(admission.hold(read));
            if (!held.get() || !writeAccess.mayWrite(workspaceId, project)) {
                return null;
            }
            // Claim the generation before writing any user or member.
            if (!observations.readersListed(projectId, listedFrom, project.getReadersGeneration())) return 0;
            var kept = new HashSet<String>();
            for (ListedMember member : listed) {
                // An erased person is resolved and excluded: no row, and the removal below deletes a stored one
                // (#6185).
                if (userService.isErased(member.lookup(), serverId)) continue;
                ProviderUser user = userService.findOrCreateUser(member.lookup(), serverId);
                // An erasure admitted after the first check leaves no mirror row to store: still an erased person.
                if (user == null && userService.isErased(member.lookup(), serverId)) continue;
                if (user == null) {
                    status.setRollbackOnly();
                    return null;
                }
                projectMembers.store(
                        projectId,
                        user.getId(),
                        member.origin().name(),
                        member.role(),
                        member.fromGroupNativeId(),
                        member.expiresAt());
                kept.add(user.getId() + ":" + member.origin().name());
            }
            int removed = projectMembers.deleteUnlisted(projectId, kept.toArray(String[]::new));
            if (removed > 0) log.info("Removed project members: projectId={}, count={}", projectId, removed);
            return kept.size();
        });
        if (!held.get() && admission.current(read)) {
            // This listing proves nothing, and it says nothing against the last one either.
            log.info("Skipped project members: reason=tokenRenewed, projectPath={}", safeProjectPath);
            return SyncResult.abortedError(0);
        }
        if (synced == null) {
            log.warn(
                    "Skipped project members: reason=userNotResolvedOrProjectNotThisWorkspaces, projectPath={}",
                    safeProjectPath);
            return incomplete(projectId);
        }
        return admission.current(read) ? SyncResult.completed(synced) : SyncResult.completed(0);
    }

    /** A list that did not complete changes no member, and they stop proving who may read the project. */
    private SyncResult incomplete(long projectId) {
        observations.readersUnlisted(projectId);
        return SyncResult.abortedError(0);
    }

    /**
     * Who reads the work of a private project, also through an invited group, as the scope's own credential sees it. It
     * names people by GitLab's user id only: an invited group's member gets no row and no profile. A listed member counts only if GitLab also lets that person open the project
     * ({@link GitLabProjectUsersClient}). A refusal is an answer, not a listing that stopped, so it ends what an earlier
     * listing proved. Only reads.
     *
     * @throws InterruptedException when the read was interrupted while waiting for the rate limit
     */
    public ReaderListing listReaders(Long scopeId, String projectPath, long projectNativeId)
            throws InterruptedException {
        try {
            // Read before the members: GitLab lists a member with the role that the project grants only once it has
            // computed the person's access, and with the role in the invited group until then.
            Set<Long> withAccess = projectUsers.list(scopeId, projectNativeId);
            // Plain instanceof checks: the TLS policy's Semgrep parser does not read record patterns with a guard.
            MemberListing members = readProjectMembers(scopeId, projectPath, READER_RELATIONS);
            if (members instanceof MemberListing.Refused) return new ReaderListing.NotListable();
            // A project now at this path is another project: its readers prove nothing about this one.
            if (!(members instanceof MemberListing.Complete complete)
                    || !Objects.equals(complete.members().projectNativeId(), projectNativeId)) {
                return new ReaderListing.Stopped(ProofReason.LISTING_INCOMPLETE);
            }
            return new ReaderListing.Listed(complete.members().members().stream()
                    .filter(member -> LEVELS_READING_WORK.contains(member.accessLevel()))
                    .map(member -> extractNumericId(member.globalId()))
                    .filter(withAccess::contains)
                    .collect(Collectors.toSet()));
        } catch (ProviderReply.ThrottleException throttle) {
            return new ReaderListing.Stopped(ProofReason.RATE_LIMITED);
        } catch (RuntimeException failure) {
            log.warn(
                    "Stopped listing the readers of a project: projectPath={}, error={}",
                    sanitizeForLog(projectPath),
                    failure.getClass().getSimpleName());
            return refused(failure)
                    ? new ReaderListing.NotListable()
                    : new ReaderListing.Stopped(ProofReason.LISTING_INCOMPLETE);
        }
    }

    /**
     * The members GitLab lists for the project at {@code projectPath} through {@code relations}, read with the scope's
     * own credential. Every page is read, outside a transaction; empty unless the listing is complete, its pages whole
     * and error-free, every entry names a user and an access level, and every page names the same project. A pending
     * e-mail invitation names nobody and is skipped. Only reads.
     *
     * @throws InterruptedException when the read was interrupted while waiting for the rate limit
     */
    public Optional<ProjectMembers> listProjectMembers(Long scopeId, String projectPath, List<String> relations)
            throws InterruptedException {
        return readProjectMembers(scopeId, projectPath, relations) instanceof MemberListing.Complete complete
                ? Optional.of(complete.members())
                : Optional.empty();
    }

    /** How one listing of a project's members ended. */
    private sealed interface MemberListing {
        record Complete(ProjectMembers members) implements MemberListing {}

        /** The listing broke off, such as on a timeout or an unreadable page. Its answer says nothing about access. */
        record Incomplete() implements MemberListing {}

        /** GitLab answered, and it shows the credential no such project or no members of it. */
        record Refused() implements MemberListing {}
    }

    private MemberListing readProjectMembers(Long scopeId, String projectPath, List<String> relations)
            throws InterruptedException {
        String safeProjectPath = Objects.requireNonNullElse(sanitizeForLog(projectPath), "<unknown>");
        Map<String, ListedMember> listedByGlobalId = new LinkedHashMap<>();
        Long projectNativeId = null;
        boolean firstPage = true;
        String cursor = null;
        String previousCursor = null;
        int page = 0;

        try {
            HttpGraphQlClient client = graphQlClientProvider.forScope(scopeId, gitLabProperties.graphqlTimeout());
            while (page < MAX_PAGINATION_PAGES) {
                graphQlClientProvider.waitIfRateLimitLow(scopeId);

                int remaining = graphQlClientProvider.getRateLimitRemaining(scopeId);
                int pageSize = adaptPageSize(LARGE_PAGE_SIZE, remaining);

                ClientGraphQlResponse response =
                        ScmGraphQlRead.execute(client.documentName(GET_PROJECT_MEMBERS_DOCUMENT)
                                .variable("fullPath", projectPath)
                                .variable("relations", relations)
                                .variable("first", pageSize)
                                .variable("after", cursor));

                var handleResult = responseHandler.handle(response, "project members for " + safeProjectPath, log);
                if (handleResult.action() == GitLabGraphQlResponseHandler.HandleResult.Action.ABORT) {
                    return response != null && refused(response)
                            ? new MemberListing.Refused()
                            : new MemberListing.Incomplete();
                }
                if (refused(Objects.requireNonNull(response))) {
                    log.warn("Stopped project member read: reason=refused, projectPath={}", safeProjectPath);
                    return new MemberListing.Refused();
                }
                if (!Objects.requireNonNull(response).getErrors().isEmpty()) {
                    log.warn("Stopped project member read: reason=fieldErrors, projectPath={}", safeProjectPath);
                    return new MemberListing.Incomplete();
                }
                if (!responseHandler.isWholePage(response, "project.projectMembers")) {
                    log.warn("Stopped project member read: reason=pageNotWhole, projectPath={}", safeProjectPath);
                    return new MemberListing.Incomplete();
                }
                // A later page that names another project, or none after one that did, is no page of this listing.
                Long pageProjectId = nativeId(response.field("project.id").getValue());
                if (firstPage) {
                    projectNativeId = pageProjectId;
                    firstPage = false;
                } else if (!Objects.equals(projectNativeId, pageProjectId)) {
                    log.warn("Stopped project member read: reason=projectChanged, projectPath={}", safeProjectPath);
                    return new MemberListing.Incomplete();
                }

                // The nodes as GitLab sent them: decoding them into maps again would drop a pending invitation's
                // "user": null.
                if (!(response.field("project.projectMembers.nodes").getValue() instanceof List<?> nodes)) {
                    log.warn("Stopped project member read: reason=pageNotWhole, projectPath={}", safeProjectPath);
                    return new MemberListing.Incomplete();
                }
                for (Object node : nodes) {
                    // A pending e-mail invitation is listed with no user and grants nobody access
                    // (GitLabGroupMemberResponse#isPendingInvitation).
                    if (node instanceof Map<?, ?> member && member.containsKey("user") && member.get("user") == null) {
                        continue;
                    }
                    ListedMember listed = ListedMember.of(node);
                    if (listed == null) {
                        log.warn(
                                "Stopped project member read: reason=unreadableMember, projectPath={}",
                                safeProjectPath);
                        return new MemberListing.Incomplete();
                    }
                    listedByGlobalId.merge(listed.globalId(), listed, ListedMember::higher);
                }

                GitLabPageInfo pageInfo = Objects.requireNonNull(
                        response.field("project.projectMembers.pageInfo").toEntity(GitLabPageInfo.class));
                if (!pageInfo.hasNextPage()) {
                    return new MemberListing.Complete(
                            new ProjectMembers(projectNativeId, List.copyOf(listedByGlobalId.values())));
                }
                cursor = pageInfo.endCursor();
                if (cursor == null
                        || responseHandler.isPaginationLoop(
                                cursor, previousCursor, "project members for " + safeProjectPath, log)) {
                    return new MemberListing.Incomplete();
                }
                previousCursor = cursor;
                page++;
            }
        } catch (SyncRunLostException | InterruptedException | ProviderReply.ThrottleException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Project member read failed: projectPath={}", safeProjectPath, e);
            if (refused(e)) return new MemberListing.Refused();
        }
        return new MemberListing.Incomplete();
    }

    /**
     * Whether GitLab refused the project or its members to the credential. GitLab has one answer for a project that
     * does not exist and for one that the credential may not see: null, without an error or with an error that names no
     * code. Any other error beside a null leaves open what GitLab would have answered.
     */
    private static boolean refused(ClientGraphQlResponse response) {
        return (answeredNull(response)
                        && response.getErrors().stream()
                                .allMatch(error -> RESOURCE_ACCESS_ERROR.equals(error.getMessage())))
                || (!hasMembers(response) && refuses(ProviderReply.graphQlSignal(response, null, error -> false)));
    }

    private static boolean refused(Exception failure) {
        var refusal = ProviderReply.refusalOf(failure);
        return refusal != null && refuses(ProviderReply.signalOf(refusal));
    }

    private static boolean hasMembers(ClientGraphQlResponse response) {
        return response.isValid() && response.field("project.projectMembers").getValue() != null;
    }

    /** A reply that leaves the field out, such as an empty one, is no answer. */
    private static boolean answeredNull(ClientGraphQlResponse response) {
        if (!(response.toMap().get("data") instanceof Map<?, ?> data) || !data.containsKey("project")) return false;
        return !(data.get("project") instanceof Map<?, ?> project)
                || (project.containsKey("projectMembers") && project.get("projectMembers") == null);
    }

    private static boolean refuses(ProviderReply.Signal signal) {
        ProviderReply reply = ProviderReply.classify(signal, Instant.now());
        return reply instanceof ProviderReply.NotFound || reply instanceof ProviderReply.Forbidden;
    }

    /** The number of a global id, or null when GitLab named none or not a readable one. */
    private static @Nullable Long nativeId(@Nullable Object globalId) {
        if (!(globalId instanceof String id)) {
            return null;
        }
        try {
            return extractNumericId(id);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * A complete listing of one project's members.
     *
     * @param projectNativeId the numeric id of the project GitLab answered for, or null when it named none
     * @param members         each listed member once, at their highest access
     */
    public record ProjectMembers(@Nullable Long projectNativeId, Collection<ListedMember> members) {}

    /**
     * One project member GitLab listed with a readable user and access level; a user listed through a direct and an
     * inherited grant holds the higher one.
     */
    public record ListedMember(
            String globalId,
            GitLabUserLookup lookup,
            int accessLevel,
            String role,
            MemberOrigin origin,
            @Nullable Long fromGroupNativeId,
            @Nullable Instant expiresAt) {

        /** The entry, or null when it does not say who the member is or what access they hold. */
        static @Nullable ListedMember of(@Nullable Object node) {
            if (!(node instanceof Map<?, ?> member)
                    || !(member.get("user") instanceof Map<?, ?> user)
                    || !(user.get("id") instanceof String globalId)
                    || !(user.get("username") instanceof String username)
                    || !(member.get("accessLevel") instanceof Map<?, ?> access)
                    || !(access.get("integerValue") instanceof Number level)
                    || !(access.get("stringValue") instanceof String role)) {
                return null;
            }
            // GitLab names a direct member of the project a project member, and everyone else a member of the group
            // that
            // gives the access.
            MemberOrigin origin = "ProjectMember".equals(member.get("__typename"))
                    ? MemberOrigin.DIRECT
                    : "GroupMember".equals(member.get("__typename")) ? MemberOrigin.INHERITED : null;
            if (origin == null) return null;
            return new ListedMember(
                    globalId,
                    GitLabUserLookup.of(
                            globalId,
                            username,
                            user.get("name") instanceof String name ? name : null,
                            user.get("avatarUrl") instanceof String avatarUrl ? avatarUrl : null,
                            user.get("webUrl") instanceof String webUrl ? webUrl : null,
                            GitLabUserLookup.botOf(user)),
                    level.intValue(),
                    role,
                    origin,
                    member.get("group") instanceof Map<?, ?> group ? nativeId(group.get("id")) : null,
                    BaseGitLabProcessor.parseGitLabTimestamp(
                            member.get("expiresAt") instanceof String expiry ? expiry : null));
        }

        ListedMember higher(ListedMember other) {
            return other.accessLevel > accessLevel ? other : this;
        }
    }
}
