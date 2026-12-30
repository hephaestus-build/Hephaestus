package de.tum.cit.aet.hephaestus.work.integrations.gitlab.user;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabSyncException;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.dto.GitLabWebhookUser;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabEventPreparation;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service for resolving GitLab users from webhook and GraphQL data.
 * <p>
 * Extracted from {@link de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.BaseGitLabProcessor}
 * to allow independent injection and reuse without requiring a processor instance.
 * <p>
 * Not conditional on GitLab being enabled because it is injected into
 * {@link de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.BaseGitLabProcessor}
 * which is always available (its subclasses handle webhook/sync events).
 */
@Service
public class GitLabUserService {

    private static final Logger log = LoggerFactory.getLogger(GitLabUserService.class);

    private static final String GET_USERS_BY_IDS_DOCUMENT = "GetUsersByIds";
    private static final String USER_GLOBAL_ID_PREFIX = "gid://gitlab/User/";

    /** The users a GitLab response reports, in the {@code GitLabUserFields} shape. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record UserNode(
            @Nullable String id,
            @Nullable String username,
            @Nullable String name,
            @Nullable String avatarUrl,
            @Nullable String webUrl,
            @Nullable String publicEmail,
            @Nullable Boolean bot) {}

    private final UserRepository userRepository;
    private final ErasedScmPeople erased;
    private final IdentityProviderLookup identityProviders;
    private final GitLabSyncProperties gitLabProperties;
    private final ObjectProvider<GitLabGraphQlClientProvider> graphQlClientProvider;
    private final ObjectProvider<GitLabGraphQlResponseHandler> responseHandler;

    public GitLabUserService(
            UserRepository userRepository,
            ErasedScmPeople erased,
            IdentityProviderLookup identityProviders,
            GitLabSyncProperties gitLabProperties,
            ObjectProvider<GitLabGraphQlClientProvider> graphQlClientProvider,
            ObjectProvider<GitLabGraphQlResponseHandler> responseHandler) {
        this.userRepository = userRepository;
        this.erased = erased;
        this.identityProviders = identityProviders;
        this.gitLabProperties = gitLabProperties;
        this.graphQlClientProvider = graphQlClientProvider;
        this.responseHandler = responseHandler;
    }

    /**
     * The profiles GitLab reports for {@code nativeIds} to the workspace's own credential. It only reads: a user GitLab
     * does not report is simply absent, and a response GitLab could not give throws, so a caller can retry.
     */
    public Map<Long, GitLabUserLookup> fetchCanonicalUsers(Long scopeId, Collection<Long> nativeIds) {
        List<Long> ids = List.copyOf(new LinkedHashSet<>(nativeIds));
        if (ids.isEmpty()) {
            return Map.of();
        }
        var client = graphQlClientProvider.getObject().forScope(scopeId, gitLabProperties.graphqlTimeout());
        GitLabGraphQlResponseHandler handler = responseHandler.getObject();
        Map<Long, GitLabUserLookup> users = new HashMap<>();
        for (int start = 0; start < ids.size(); start += GitLabSyncConstants.LARGE_PAGE_SIZE) {
            List<Long> page = ids.subList(start, Math.min(ids.size(), start + GitLabSyncConstants.LARGE_PAGE_SIZE));
            List<String> globalIds = new ArrayList<>(page.size());
            page.forEach(id -> globalIds.add(USER_GLOBAL_ID_PREFIX + id));
            ClientGraphQlResponse response = ScmGraphQlRead.execute(client.documentName(GET_USERS_BY_IDS_DOCUMENT)
                    .variable("ids", globalIds)
                    .variable("first", globalIds.size()));
            if (handler.handle(response, "users", log).action()
                            != GitLabGraphQlResponseHandler.HandleResult.Action.CONTINUE
                    || !Objects.requireNonNull(response).getErrors().isEmpty()
                    || response.field("users.nodes").getValue() == null) {
                GitLabSyncException failure =
                        GitLabSyncException.unanswered("GitLab did not report the requested users", response);
                throw failure;
            }
            List<UserNode> nodes =
                    Objects.requireNonNull(response).field("users.nodes").toEntityList(UserNode.class);
            for (UserNode node : nodes) {
                String globalId = node.id();
                String username = node.username();
                if (globalId == null || username == null) {
                    continue;
                }
                long nativeId = GitLabSyncConstants.extractNumericId(globalId);
                if (page.contains(nativeId)) {
                    users.put(
                            nativeId,
                            new GitLabUserLookup(
                                    globalId,
                                    username,
                                    node.name(),
                                    node.avatarUrl(),
                                    node.webUrl(),
                                    node.publicEmail(),
                                    node.bot()));
                }
            }
        }
        return users;
    }

    /**
     * Resolves a GitLab avatar URL, prepending the server base URL for relative paths.
     * GitLab self-hosted instances return relative paths like {@code /uploads/-/system/user/avatar/123/avatar.png}.
     */
    private String resolveAvatarUrl(@Nullable String avatarUrl, long providerId) {
        if (avatarUrl == null || avatarUrl.isEmpty()) {
            return "";
        }
        if (avatarUrl.startsWith("/")) {
            return serverUrlOf(providerId) + avatarUrl;
        }
        return avatarUrl;
    }

    private String serverUrlOf(long providerId) {
        return GitLabCalls.serverUrlOf(
                identityProviders.findById(providerId).orElseThrow().serverUrl());
    }

    /**
     * The user a webhook names, stored as GitLab reported it for the delivery being handled; {@code null} without an
     * admitted route or when GitLab did not report the user. The body is only as trustworthy as the group owner who
     * could shape it, and a user row is shared by every workspace, so the body's profile is never written.
     */
    @Nullable
    public User findOrCreateUser(@Nullable GitLabWebhookUser dto, Long providerId) {
        if (dto == null || dto.id() == null) {
            return null;
        }
        if (GitLabEventPreparation.current().isEmpty()) {
            log.warn("Skipped user: reason=noAdmittedRoute");
            return null;
        }
        return storeReportedUser(dto.id(), providerId);
    }

    /**
     * The user {@code nativeId} as GitLab reported it for the delivery being handled on a connection route, stored with
     * that profile; {@code null} when GitLab did not report the user. A stale row that still holds the reported login
     * gives it up, as in the group member sync. Joins the caller's write transaction, which holds the connection's
     * lifecycle lock, so the login lock, the freed login and the stored profile commit with the handler's writes.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Nullable
    public User findOrCreateReportedUser(long nativeId, Long providerId) {
        return storeReportedUser(nativeId, providerId);
    }

    private @Nullable User storeReportedUser(long nativeId, Long providerId) {
        Optional<GitLabUserLookup> reported = GitLabEventPreparation.reportedUser(nativeId);
        String login = reported.map(GitLabUserLookup::username).orElse(null);
        if (reported.isEmpty() || login == null) {
            log.warn("Skipped user: reason=notReportedByGitLab");
            return null;
        }
        return upsertLookup(reported.get(), providerId);
    }

    /**
     * Finds or creates a user from GraphQL data.
     * <p>
     * {@code @Transactional} is required because the underlying {@code upsertUser} is a
     * {@code @Modifying} native query. Callers with access to the {@code GitLabUserFields}
     * GraphQL fragment should populate {@link GitLabUserLookup#publicEmail()} so that
     * downstream commit-author resolution can match by email.
     */
    @Transactional
    @Nullable
    public User findOrCreateUser(GitLabUserLookup lookup, Long providerId) {
        return upsertLookup(lookup, providerId);
    }

    /**
     * The row of an erased person who is the author of an item, or {@code null} when the ID names nobody or no erased
     * person. A person whom the mirror never held gets an empty row here, and nowhere else. The item triggers know an
     * erased author only by that row: without it, the item would keep its text under no author (#6208).
     */
    @Transactional
    @Nullable
    public User erasedAuthor(@Nullable Long nativeId, Long providerId) {
        if (nativeId == null || !erased.erased(providerId, nativeId)) return null;
        userRepository.storeErasedTombstone(nativeId, providerId);
        return userRepository.findByNativeIdAndProviderId(nativeId, providerId).orElse(null);
    }

    /**
     * Whether a webhook's native user ID names an erased person. An item refresh links them as no assignee or requested
     * reviewer again (#6188). The database triggers refuse such a row too, but a skipped row would stay in the session's
     * collection.
     */
    public boolean erased(long providerId, @Nullable Long nativeId) {
        return nativeId != null && erased.erased(providerId, nativeId);
    }

    /**
     * Whether a roster listing names an erased person (#6185). A roster sync leaves that person out before it stores
     * anything, so the listing stays complete without them and stale removal ends what they held.
     */
    public boolean isErased(GitLabUserLookup lookup, Long providerId) {
        return erased(providerId, userId(lookup));
    }

    /** The person whom a lookup names, as their person-data fence knows them, or empty when it names no readable user. */
    public Optional<PersonIdentity> identity(GitLabUserLookup lookup, long providerId) {
        return Optional.ofNullable(nativeId(lookup)).map(id -> new PersonIdentity(providerId, Long.toString(id), null));
    }

    private @Nullable User upsertLookup(@Nullable GitLabUserLookup lookup, Long providerId) {
        Long nativeId = nativeId(lookup);
        if (nativeId == null) return null;
        // An erased person's row keeps its tombstone, and their stale login must not rename another person's row
        // (#6185).
        if (erased.erased(providerId, nativeId))
            return userRepository
                    .findByNativeIdAndProviderId(nativeId, providerId)
                    .orElse(null);
        String username = Objects.requireNonNull(Objects.requireNonNull(lookup).username());
        if (userRepository.tryAcquireLoginLock(username, providerId)) {
            userRepository.freeLoginConflicts(username, nativeId, providerId);
        }
        String resolvedName = lookup.name() != null ? lookup.name() : username;
        String resolvedAvatarUrl = resolveAvatarUrl(lookup.avatarUrl(), providerId);
        String resolvedHtmlUrl = lookup.webUrl() != null ? lookup.webUrl() : (serverUrlOf(providerId) + "/" + username);
        String resolvedEmail =
                (lookup.publicEmail() != null && !lookup.publicEmail().isBlank()) ? lookup.publicEmail() : null;

        userRepository.upsertUser(
                nativeId,
                providerId,
                username,
                resolvedName,
                resolvedAvatarUrl,
                resolvedHtmlUrl,
                GitLabUserClassifier.nativeType(lookup.bot()),
                GitLabUserClassifier.insertionType(username, lookup.bot()),
                resolvedEmail,
                null, // createdAt — not in GraphQL user data
                null // updatedAt — not in GraphQL user data
                );

        return userRepository.findByNativeIdAndProviderId(nativeId, providerId).orElse(null);
    }

    /** The native ID a lookup names, or null when it names no readable user. */
    private static @Nullable Long nativeId(@Nullable GitLabUserLookup lookup) {
        return lookup == null || lookup.username() == null ? null : userId(lookup);
    }

    /**
     * GitLab's user ID in a lookup's global ID, also when the lookup has no username. It decides whether the lookup names
     * an erased person.
     */
    public static @Nullable Long userId(@Nullable GitLabUserLookup lookup) {
        if (lookup == null || lookup.globalId() == null) {
            return null;
        }
        try {
            return GitLabSyncConstants.extractNumericId(lookup.globalId());
        } catch (IllegalArgumentException e) {
            log.warn("Skipped user resolution: reason=invalidGlobalId");
            return null;
        }
    }
}
