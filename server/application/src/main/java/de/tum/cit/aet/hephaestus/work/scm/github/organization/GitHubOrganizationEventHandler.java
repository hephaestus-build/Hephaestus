package de.tum.cit.aet.hephaestus.work.scm.github.organization;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubEventType;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMemberRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubAccessReader;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubEventAction;
import de.tum.cit.aet.hephaestus.work.scm.github.organization.dto.GitHubOrganizationEventDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.repository.collaborator.GitHubReaderRemovals;
import de.tum.cit.aet.hephaestus.work.scm.github.user.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.work.scm.workspace.adapter.WorkspaceOrganizationMembershipAdapter;
import de.tum.cit.aet.hephaestus.work.scm.workspace.adapter.WorkspaceOrganizationMembershipAdapter.MembershipChangedEvent;
import de.tum.cit.aet.hephaestus.workspaces.spi.ScopeIdResolver;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Handles GitHub organization webhook events.
 */
@Component
public class GitHubOrganizationEventHandler implements ProviderEventHandler<GitHubOrganizationEventDTO> {
    private static final EventTypeKey KEY =
            new EventTypeKey(IntegrationKind.GITHUB, "organization." + GitHubEventType.ORGANIZATION.getValue());

    private static final Logger log = LoggerFactory.getLogger(GitHubOrganizationEventHandler.class);

    private static final String GITHUB_SERVER_URL = "https://github.com";

    private final GitHubOrganizationProcessor organizationProcessor;
    private final GitHubUserProcessor userProcessor;
    private final IdentityProviderLookup identityProviders;
    private final OrganizationMembershipRepository membershipRepository;
    private final UserRepository userRepository;
    private final WorkspaceOrganizationMembershipAdapter membershipListener;
    private final ScopeIdResolver scopeIdResolver;
    private final GitHubAccessReader accessReader;
    private final GitHubReaderRemovals readerRemovals;
    private final GitHubMemberHold memberHold;

    GitHubOrganizationEventHandler(
            GitHubOrganizationProcessor organizationProcessor,
            GitHubUserProcessor userProcessor,
            IdentityProviderLookup identityProviders,
            OrganizationMembershipRepository membershipRepository,
            UserRepository userRepository,
            WorkspaceOrganizationMembershipAdapter membershipListener,
            ScopeIdResolver scopeIdResolver,
            GitHubAccessReader accessReader,
            GitHubReaderRemovals readerRemovals,
            GitHubMemberHold memberHold) {
        this.organizationProcessor = organizationProcessor;
        this.userProcessor = userProcessor;
        this.identityProviders = identityProviders;
        this.membershipRepository = membershipRepository;
        this.userRepository = userRepository;
        this.membershipListener = membershipListener;
        this.scopeIdResolver = scopeIdResolver;
        this.accessReader = accessReader;
        this.readerRemovals = readerRemovals;
        this.memberHold = memberHold;
    }

    @Override
    public EventTypeKey key() {
        return KEY;
    }

    @Override
    public Class<GitHubOrganizationEventDTO> payloadType() {
        return GitHubOrganizationEventDTO.class;
    }

    /**
     * A member event names the person whose membership changed; what is stored is the membership GitHub reports now.
     * A delivery can arrive again after a later change, and the body's own membership would then restore it. The read
     * runs before the write transaction.
     */
    @Override
    public void handle(GitHubOrganizationEventDTO event, EventAttempt attempt) {
        if (!isMemberEvent(event)) {
            attempt.once(() -> handleEvent(event));
            return;
        }
        Optional<CurrentMembership> current = currentMembership(event);
        if (current.isEmpty()) return;
        attempt.once(() -> applyMembership(event, current.get()));
    }

    private void handleEvent(GitHubOrganizationEventDTO event) {
        var orgDto = event.organization();

        if (orgDto == null) {
            log.warn("Received organization event with missing data: action={}", event.action());
            return;
        }

        log.debug("Received organization event: action={}, orgId={}", event.action(), orgDto.id());

        // Resolve GitHub provider ID for user upsert
        Long providerId = identityProviders
                .findId(IdentityProviderType.GITHUB, GITHUB_SERVER_URL)
                .orElseThrow(() -> new IllegalStateException("IdentityProvider not found for GitHub"));
        // The payload carries GitHub's ids. Memberships and their events use the stored organization's and person's
        // ids.
        Long nativeOrganizationId = Objects.requireNonNull(orgDto.id());

        if (isMemberEvent(event)) {
            throw new IllegalStateException("A member event reads GitHub before its write transaction; dispatch it");
        }
        switch (event.actionType()) {
            case GitHubEventAction.Organization.MEMBER_ADDED, GitHubEventAction.Organization.MEMBER_REMOVED ->
                log.warn("Received organization member event with missing membership: action={}", event.action());
            case GitHubEventAction.Organization.RENAMED ->
                organizationProcessor.rename(nativeOrganizationId, orgDto.login(), providerId);
            case GitHubEventAction.Organization.DELETED ->
                organizationProcessor.delete(nativeOrganizationId, providerId);
            default -> organizationProcessor.process(orgDto, providerId);
        }
    }

    private static boolean isMemberEvent(GitHubOrganizationEventDTO event) {
        return event.organization() != null
                && event.membership() != null
                && event.membership().user() != null
                && (event.actionType() == GitHubEventAction.Organization.MEMBER_ADDED
                        || event.actionType() == GitHubEventAction.Organization.MEMBER_REMOVED);
    }

    /** The person's membership as GitHub reports it now: their role and the connection that read it, or neither. */
    private record CurrentMembership(
            @Nullable String role, @Nullable SourceGrant grant) {
        static final CurrentMembership NONE = new CurrentMembership(null, null);
    }

    /**
     * Reads the membership without a transaction. Empty when no active workspace reads the organization, so there is
     * no token to read with and nothing to grant. A removal that cannot be read is applied, because removing access is
     * the safe direction; an addition that cannot be read fails, and the delivery is retried. An answer from another
     * organization on the login settles no addition: the next full sync stores the person.
     */
    private Optional<CurrentMembership> currentMembership(GitHubOrganizationEventDTO event) {
        String organization = event.organization().login();
        Long nativeOrganizationId = event.organization().id();
        Long userId = event.membership().user().id();
        Optional<Long> scopeId = scopeIdResolver.findScopeIdByOrgLogin(organization);
        if (userId == null || nativeOrganizationId == null || scopeId.isEmpty()) {
            log.debug("Skipped organization member event: reason=missingIdOrWorkspace, action={}", event.action());
            return Optional.empty();
        }
        boolean removed = event.actionType() == GitHubEventAction.Organization.MEMBER_REMOVED;
        SourceGrant grant = memberHold.find(scopeId.get()).orElse(null);
        if (grant == null) {
            // A workspace that cannot read GitHub still applies a removal: removing access is the safe direction.
            log.debug("Organization member event without a GitHub read: reason=unreadable, action={}", event.action());
            return removed ? Optional.of(CurrentMembership.NONE) : Optional.empty();
        }
        try {
            Optional<String> current = accessReader.organizationRole(scopeId.get(), organization, userId);
            if ((!removed || current.isPresent())
                    && !accessReader.organizationMatches(scopeId.get(), organization, nativeOrganizationId)) {
                log.info(
                        "Organization member event without an answer for its organization: reason=idNotConfirmed, action={}",
                        event.action());
                return removed ? Optional.of(CurrentMembership.NONE) : Optional.empty();
            }
            return Optional.of(
                    current.map(role -> new CurrentMembership(role, grant)).orElse(CurrentMembership.NONE));
        } catch (RuntimeException readFailed) {
            if (!removed) throw readFailed;
            log.warn(
                    "Applied organization member removal without reading GitHub: error={}",
                    readFailed.getClass().getSimpleName());
            return Optional.of(CurrentMembership.NONE);
        }
    }

    private void applyMembership(GitHubOrganizationEventDTO event, CurrentMembership current) {
        Long providerId = identityProviders
                .findId(IdentityProviderType.GITHUB, GITHUB_SERVER_URL)
                .orElseThrow(() -> new IllegalStateException("IdentityProvider not found for GitHub"));
        var orgDto = event.organization();
        var userDto = event.membership().user();
        long nativeOrganizationId = Objects.requireNonNull(orgDto.id());
        Long organizationId = organizationProcessor.storedId(nativeOrganizationId, providerId);
        if (organizationId == null) {
            log.debug(
                    "Skipped organization member event: reason=unknownOrganization, action={}, nativeOrgId={}",
                    event.action(),
                    nativeOrganizationId);
            return;
        }
        SourceGrant grant = current.grant();
        if (current.role() != null && grant != null) {
            Long nativeUserId = Objects.requireNonNull(userDto.getDatabaseId());
            // Held before the person is stored, because that row commits in a transaction of its own.
            if (!memberHold.hold(grant, new PersonIdentity(providerId, Long.toString(nativeUserId), null))) {
                // A return would commit the step, and no later delivery of the event could store the member.
                throw new ConnectionEndedException(grant.workspaceId());
            }
            User user = userProcessor.ensureExists(userDto, providerId);
            if (user == null) {
                // An erased person with no mirror row: there is nothing to store, and nothing stored to remove.
                log.debug(
                        "Skipped organization member event: reason=userNotStored, orgId={}, userNativeId={}",
                        organizationId,
                        userDto.getDatabaseId());
                return;
            }
            Long userId = Objects.requireNonNull(user.getId());
            OrganizationMemberRole role = parseRole(current.role());
            boolean erasedPerson = userProcessor.erased(providerId, nativeUserId);
            if (erasedPerson || membershipRepository.upsertMembership(organizationId, userId, role) == 0) {
                // An erased person gets no membership. A stored one is removed, and so is the grant it gave (#6185).
                membershipRepository.deleteByOrganizationIdAndUserIdIn(organizationId, List.of(userId));
                log.info("Removed organization membership: reason=erased, orgId={}, userId={}", organizationId, userId);
                membershipListener.onMemberRemoved(
                        new MembershipChangedEvent(organizationId, orgDto.login(), userId, userDto.login(), null));
                return;
            }
            log.info(
                    "Stored organization membership: orgId={}, userNativeId={}, role={}",
                    organizationId,
                    userDto.getDatabaseId(),
                    role);
            membershipListener.onMemberAdded(new MembershipChangedEvent(
                    organizationId, orgDto.login(), userId, userDto.login(), current.role()));
            return;
        }
        // Also when the mirror knows no such user: a listing that found the person may not have stored them yet.
        readerRemovals.removedFromOrganization(providerId, userDto.id(), orgDto.login());
        var user = userRepository.findByNativeIdAndProviderId(Objects.requireNonNull(userDto.id()), providerId);
        if (user.isEmpty()) {
            log.debug(
                    "Skipped member removal: reason=unknownUser, orgId={}, userNativeId={}",
                    organizationId,
                    userDto.getDatabaseId());
            return;
        }
        Long userId = Objects.requireNonNull(user.get().getId());
        membershipRepository.deleteByOrganizationIdAndUserIdIn(organizationId, List.of(userId));
        log.info("Removed organization membership: orgId={}, userId={}", organizationId, userId);
        membershipListener.onMemberRemoved(
                new MembershipChangedEvent(organizationId, orgDto.login(), userId, userDto.login(), null));
    }

    /**
     * Parses a role string from webhook events to the OrganizationMemberRole enum.
     *
     * @param roleString the role string from the webhook (e.g., "admin", "member")
     * @return the corresponding OrganizationMemberRole, defaulting to MEMBER if unknown
     */
    private OrganizationMemberRole parseRole(String roleString) {
        if (roleString == null) {
            return OrganizationMemberRole.MEMBER;
        }
        return switch (roleString.toUpperCase(Locale.ROOT)) {
            case "ADMIN" -> OrganizationMemberRole.ADMIN;
            default -> OrganizationMemberRole.MEMBER;
        };
    }
}
