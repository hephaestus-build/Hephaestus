package de.tum.cit.aet.hephaestus.integration.scm.gitlab.repository.collaborator;

import static de.tum.cit.aet.hephaestus.core.LoggingUtils.sanitizeForLog;
import static de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabSyncConstants.MAX_PAGINATION_PAGES;
import static de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabSyncConstants.adaptPageSize;
import static de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabSyncConstants.extractNumericId;

import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.collaborator.RepositoryCollaborator;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.collaborator.RepositoryCollaboratorRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabProperties;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabSyncException;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.graphql.GitLabPageInfo;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.workspace.GitLabWorkspaceLinkService;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ProviderReply;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SyncResult;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.ProofReason;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.RepositoryReadersProvider.ReaderListing;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Synchronizes GitLab project members as repository collaborators.
 * <p>
 * Uses the GitLab GraphQL {@code project.projectMembers} connection to
 * fetch all members with their access levels, then maps them to
 * {@link RepositoryCollaborator} entities.
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabCollaboratorSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitLabCollaboratorSyncService.class);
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

    private final RepositoryCollaboratorRepository collaboratorRepository;
    private final RepositoryObservationStore observations;
    private final GitLabGraphQlClientProvider graphQlClientProvider;
    private final GitLabGraphQlResponseHandler responseHandler;
    private final GitLabUserService userService;
    private final GitLabProperties gitLabProperties;
    private final TransactionTemplate transactionTemplate;
    private final GitLabWorkspaceLinkService workspaceLinkService;
    private final GitLabProjectAdmission admission;
    private final GitLabProjectUsersClient projectUsers;

    public GitLabCollaboratorSyncService(
            RepositoryCollaboratorRepository collaboratorRepository,
            RepositoryObservationStore observations,
            GitLabGraphQlClientProvider graphQlClientProvider,
            GitLabGraphQlResponseHandler responseHandler,
            GitLabUserService userService,
            GitLabProperties gitLabProperties,
            TransactionTemplate transactionTemplate,
            GitLabWorkspaceLinkService workspaceLinkService,
            GitLabProjectAdmission admission,
            GitLabProjectUsersClient projectUsers) {
        this.collaboratorRepository = collaboratorRepository;
        this.observations = observations;
        this.graphQlClientProvider = graphQlClientProvider;
        this.responseHandler = responseHandler;
        this.userService = userService;
        this.gitLabProperties = gitLabProperties;
        this.transactionTemplate = transactionTemplate;
        this.workspaceLinkService = workspaceLinkService;
        this.admission = admission;
        this.projectUsers = projectUsers;
    }

    /**
     * Syncs all collaborators for a repository from GitLab.
     * <p>
     * Only the scope that owns the project per {@link GitLabWorkspaceLinkService#mayWriteRepository} syncs it.
     * Every page is read before anything is written, outside a transaction. Only a complete listing, whose pages
     * are whole and error-free and whose entries all name a user and an access level, is applied, in one short
     * transaction that also removes the collaborators it no longer lists and records the listing as proof of who may
     * read the project. Anything less changes no collaborator, because a collaborator is a team member through
     * {@code GitLabTeamSyncService} and a false removal here would revoke a student's workspace access. It only clears
     * that proof.
     *
     * @param scopeId      the workspace scope ID
     * @param repository   the repository to sync collaborators for
     * @return sync result
     */
    public SyncResult syncCollaboratorsForRepository(Long scopeId, Repository repository) {
        return admission
                .capture(scopeId, repository)
                .map(read -> syncCollaboratorsForRepository(scopeId, repository, read))
                .orElseGet(() -> SyncResult.completed(0));
    }

    public SyncResult syncCollaboratorsForRepository(
            Long scopeId, Repository repository, GitLabProjectAdmission.ProjectRead read) {
        String projectPath = repository.getNameWithOwner();
        Long repositoryId = repository.getId();
        String safeProjectPath = Objects.requireNonNullElse(sanitizeForLog(projectPath), "<unknown>");
        // The scope's client reads its own instance, so its answer belongs only on a repository row of that instance.
        Long providerId = repository.getProvider() == null
                ? null
                : repository.getProvider().getId();
        // Collaborator rows are shared by every workspace monitoring the project and decide project-only team
        // membership, so only the scope whose reading of the project is authoritative replaces them.
        if (providerId == null || !workspaceLinkService.mayWriteRepository(scopeId, repository)) {
            log.warn("Skipped collaborator sync: reason=repositoryNotThisScopes, projectPath={}", safeProjectPath);
            return SyncResult.abortedError(0);
        }

        // A change after the first page is read may be missing from the listing, so the proof dates from then.
        Instant listedFrom = Instant.now();
        Optional<ProjectMembers> listing;
        try {
            listing = listProjectMembers(scopeId, projectPath, EFFECTIVE_RELATIONS);
        } catch (ProviderReply.ThrottleException throttle) {
            return SyncResult.abortedRateLimit(0);
        } catch (InterruptedException e) {
            log.info("Collaborator sync interrupted: projectPath={}", safeProjectPath);
            // Before the interrupt is restored, which would refuse the database connection.
            try {
                incomplete(repositoryId);
            } finally {
                Thread.currentThread().interrupt();
            }
            return SyncResult.abortedRateLimit(0);
        }

        if (listing.isEmpty()) {
            log.warn("Skipped collaborator changes: reason=incompleteListing, projectPath={}", safeProjectPath);
            return incomplete(repositoryId);
        }
        // A project now at this path is another project: its members prove nothing about the monitored one.
        if (!Objects.equals(listing.get().projectNativeId(), read.nativeId())) {
            log.warn("Skipped collaborator changes: reason=projectChanged, projectPath={}", safeProjectPath);
            return incomplete(repositoryId);
        }
        Collection<ListedCollaborator> listed = listing.get().members();
        Integer synced = transactionTemplate.execute(status -> {
            // The monitor, the connection or the group link may have changed while GitLab was being read.
            if (!admission.hold(read) || !workspaceLinkService.mayWriteRepository(scopeId, repository)) {
                return null;
            }
            // Claim the generation before writing any user or collaborator.
            if (!observations.readersListed(repositoryId, listedFrom, repository.getReadersGeneration())) return 0;
            Set<Long> syncedUserIds = new HashSet<>();
            for (ListedCollaborator member : listed) {
                // An erased person is resolved and excluded: no relation, and stale removal deletes a stored one
                // (#6185).
                if (userService.isErased(member.lookup(), providerId)) continue;
                User user = userService.findOrCreateUser(member.lookup(), providerId);
                // An erasure admitted after the first check leaves no mirror row to store: still an erased person.
                if (user == null && userService.isErased(member.lookup(), providerId)) continue;
                if (user == null) {
                    status.setRollbackOnly();
                    return null;
                }
                syncedUserIds.add(user.getId());
                RepositoryCollaborator collaborator = collaboratorRepository
                        .findByRepositoryIdAndUserId(repositoryId, user.getId())
                        .orElse(null);
                if (collaborator == null) {
                    collaborator = new RepositoryCollaborator(repository, user, member.permission());
                } else {
                    collaborator.updatePermission(member.permission());
                }
                collaboratorRepository.save(collaborator);
            }
            removeStaleCollaborators(repositoryId, syncedUserIds);
            return syncedUserIds.size();
        });
        if (synced == null) {
            log.warn(
                    "Skipped collaborator changes: reason=userNotResolvedOrRepositoryNotThisScopes, projectPath={}",
                    safeProjectPath);
            return incomplete(repositoryId);
        }
        return admission.current(read) ? SyncResult.completed(synced) : SyncResult.completed(0);
    }

    /** A listing that did not complete changes no collaborator, and they stop proving who may read the project. */
    private SyncResult incomplete(Long repositoryId) {
        observations.readersUnlisted(repositoryId);
        return SyncResult.abortedError(0);
    }

    /**
     * Who reads the work of a private project, also through an invited group, as the scope's own credential sees it. It
     * names people by GitLab's user id only: an invited group's member is no collaborator, and so joins no team, and
     * gets no mirrored profile. A listed member counts only if GitLab also lets that person open the project
     * ({@link GitLabProjectUsersClient}). A refusal is an answer, not a listing that stopped, so it ends what an earlier
     * listing proved. Only reads.
     *
     * @throws InterruptedException when the read was interrupted while waiting for the rate limit
     */
    public ReaderListing listReaders(Long scopeId, String projectPath, long projectNativeId)
            throws InterruptedException {
        var readingWork = RepositoryCollaborator.Permission.readingWork(IdentityProviderType.GITLAB);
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
                    .filter(member -> readingWork.contains(member.permission()))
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
        Map<String, ListedCollaborator> listedByGlobalId = new LinkedHashMap<>();
        Long projectNativeId = null;
        boolean firstPage = true;
        String cursor = null;
        String previousCursor = null;
        int page = 0;

        try {
            while (page < MAX_PAGINATION_PAGES) {
                graphQlClientProvider.acquirePermission();
                graphQlClientProvider.waitIfRateLimitLow(scopeId);

                int remaining = graphQlClientProvider.getRateLimitRemaining(scopeId);
                int pageSize = adaptPageSize(LARGE_PAGE_SIZE, remaining);

                HttpGraphQlClient client = graphQlClientProvider.forScope(scopeId);
                ClientGraphQlResponse response = ScmGraphQlRead.execute(
                        client.documentName(GET_PROJECT_MEMBERS_DOCUMENT)
                                .variable("fullPath", projectPath)
                                .variable("relations", relations)
                                .variable("first", pageSize)
                                .variable("after", cursor),
                        gitLabProperties.graphqlTimeout());

                var handleResult = responseHandler.handle(response, "collaborators for " + safeProjectPath, log);
                if (handleResult.action() == GitLabGraphQlResponseHandler.HandleResult.Action.RETRY) {
                    continue;
                }
                if (handleResult.action() == GitLabGraphQlResponseHandler.HandleResult.Action.ABORT) {
                    graphQlClientProvider.recordFailure(
                            new GitLabSyncException("Invalid response for project members"));
                    return response != null && refused(response)
                            ? new MemberListing.Refused()
                            : new MemberListing.Incomplete();
                }
                graphQlClientProvider.recordSuccess();
                if (refused(Objects.requireNonNull(response))) {
                    log.warn("Stopped collaborator sync: reason=refused, projectPath={}", safeProjectPath);
                    return new MemberListing.Refused();
                }
                if (!Objects.requireNonNull(response).getErrors().isEmpty()) {
                    log.warn("Stopped collaborator sync: reason=fieldErrors, projectPath={}", safeProjectPath);
                    return new MemberListing.Incomplete();
                }
                if (!responseHandler.isWholePage(response, "project.projectMembers")) {
                    log.warn("Stopped collaborator sync: reason=pageNotWhole, projectPath={}", safeProjectPath);
                    return new MemberListing.Incomplete();
                }
                // A later page that names another project, or none after one that did, is no page of this listing.
                Long pageProjectId =
                        projectNativeId(response.field("project.id").getValue());
                if (firstPage) {
                    projectNativeId = pageProjectId;
                    firstPage = false;
                } else if (!Objects.equals(projectNativeId, pageProjectId)) {
                    log.warn("Stopped collaborator sync: reason=projectChanged, projectPath={}", safeProjectPath);
                    return new MemberListing.Incomplete();
                }

                // The nodes as GitLab sent them: decoding them into maps again would drop a pending invitation's
                // "user": null.
                if (!(response.field("project.projectMembers.nodes").getValue() instanceof List<?> nodes)) {
                    log.warn("Stopped collaborator sync: reason=pageNotWhole, projectPath={}", safeProjectPath);
                    return new MemberListing.Incomplete();
                }
                for (Object node : nodes) {
                    // A pending e-mail invitation is listed with no user and grants nobody access
                    // (GitLabGroupMemberResponse#isPendingInvitation).
                    if (node instanceof Map<?, ?> member && member.containsKey("user") && member.get("user") == null) {
                        continue;
                    }
                    ListedCollaborator listed = ListedCollaborator.of(node);
                    if (listed == null) {
                        log.warn("Stopped collaborator sync: reason=unreadableMember, projectPath={}", safeProjectPath);
                        return new MemberListing.Incomplete();
                    }
                    listedByGlobalId.merge(listed.globalId(), listed, ListedCollaborator::higher);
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
                                cursor, previousCursor, "collaborators for " + safeProjectPath, log)) {
                    return new MemberListing.Incomplete();
                }
                previousCursor = cursor;
                page++;
            }
        } catch (InterruptedException | ProviderReply.ThrottleException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Collaborator sync failed: projectPath={}", safeProjectPath, e);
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
        return reply instanceof ProviderReply.NotFound || reply instanceof ProviderReply.AuthLost;
    }

    /** The numeric project id of a GitLab project GID, or null when GitLab named none or not a readable one. */
    private static @Nullable Long projectNativeId(@Nullable Object globalId) {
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
    public record ProjectMembers(@Nullable Long projectNativeId, Collection<ListedCollaborator> members) {}

    /**
     * One project member GitLab listed with a readable user and access level; a user listed through a direct and an
     * inherited grant holds the higher one.
     */
    public record ListedCollaborator(String globalId, GitLabUserLookup lookup, int accessLevel) {

        /** The entry, or null when it does not say who the member is or what access they hold. */
        static @Nullable ListedCollaborator of(@Nullable Object node) {
            if (!(node instanceof Map<?, ?> member)
                    || !(member.get("user") instanceof Map<?, ?> user)
                    || !(user.get("id") instanceof String globalId)
                    || !(user.get("username") instanceof String username)
                    || !(member.get("accessLevel") instanceof Map<?, ?> access)
                    || !(access.get("integerValue") instanceof Number level)) {
                return null;
            }
            return new ListedCollaborator(
                    globalId,
                    GitLabUserLookup.of(
                            globalId,
                            username,
                            user.get("name") instanceof String name ? name : null,
                            user.get("avatarUrl") instanceof String avatarUrl ? avatarUrl : null,
                            user.get("webUrl") instanceof String webUrl ? webUrl : null,
                            GitLabUserLookup.botOf(user)),
                    level.intValue());
        }

        RepositoryCollaborator.Permission permission() {
            return mapGitLabAccessLevel(accessLevel);
        }

        ListedCollaborator higher(ListedCollaborator other) {
            return other.accessLevel > accessLevel ? other : this;
        }
    }

    private void removeStaleCollaborators(Long repositoryId, Set<Long> syncedUserIds) {
        List<RepositoryCollaborator> existing = collaboratorRepository.findByRepository_Id(repositoryId);
        int removed = 0;
        for (RepositoryCollaborator collab : existing) {
            if (!syncedUserIds.contains(collab.getUser().getId())) {
                collaboratorRepository.delete(collab);
                removed++;
            }
        }
        if (removed > 0) {
            log.info("Removed stale collaborators: repoId={}, count={}", repositoryId, removed);
        }
    }

    /**
     * Maps GitLab integer access levels to RepositoryCollaborator.Permission.
     * <ul>
     *   <li>10 (Guest) → READ</li>
     *   <li>20 (Reporter) → TRIAGE</li>
     *   <li>30 (Developer) → WRITE</li>
     *   <li>40 (Maintainer) → MAINTAIN</li>
     *   <li>50 (Owner) → ADMIN</li>
     * </ul>
     */
    static RepositoryCollaborator.Permission mapGitLabAccessLevel(int level) {
        return switch (level) {
            case 10 -> RepositoryCollaborator.Permission.READ;
            case 20 -> RepositoryCollaborator.Permission.TRIAGE;
            case 30 -> RepositoryCollaborator.Permission.WRITE;
            case 40 -> RepositoryCollaborator.Permission.MAINTAIN;
            case 50 -> RepositoryCollaborator.Permission.ADMIN;
            default -> RepositoryCollaborator.Permission.UNKNOWN;
        };
    }
}
