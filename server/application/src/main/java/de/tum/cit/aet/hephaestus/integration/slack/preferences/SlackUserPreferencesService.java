package de.tum.cit.aet.hephaestus.integration.slack.preferences;

import de.tum.cit.aet.hephaestus.core.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.core.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.core.authority.spi.AccountGenerations;
import de.tum.cit.aet.hephaestus.core.authority.spi.AuthorityGenerations;
import de.tum.cit.aet.hephaestus.core.authority.spi.BindingGenerations;
import de.tum.cit.aet.hephaestus.core.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackPersonalContextGrant;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackPersonalContextGrantRepository;
import de.tum.cit.aet.hephaestus.integration.slack.events.SlackParticipantConsentService;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceSummaryQuery;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackUserPreferencesService {

    static final String SLACK_SERVER_URL = "https://slack.com";

    private final AccountIdentityQuery accountIdentityQuery;
    private final AccountMembershipQuery membershipQuery;
    private final GitProviderRegistry gitProviderRegistry;
    private final ConnectionService connectionRepository;
    private final SlackParticipantConsentRepository participantConsentRepository;
    private final SlackMonitoredChannelRepository monitoredChannelRepository;
    private final SlackParticipantConsentService participantConsentService;
    private final WorkspaceSummaryQuery workspaceSummaryQuery;
    private final SlackPersonalContextGrantRepository grants;
    private final AccountGenerations accounts;
    private final AuthorityGenerations memberships;
    private final BindingGenerations bindings;
    private final Clock clock;

    public SlackUserPreferencesService(
            AccountIdentityQuery accountIdentityQuery,
            AccountMembershipQuery membershipQuery,
            GitProviderRegistry gitProviderRegistry,
            ConnectionService connectionRepository,
            SlackParticipantConsentRepository participantConsentRepository,
            SlackMonitoredChannelRepository monitoredChannelRepository,
            SlackParticipantConsentService participantConsentService,
            WorkspaceSummaryQuery workspaceSummaryQuery,
            SlackPersonalContextGrantRepository grants,
            AccountGenerations accounts,
            AuthorityGenerations memberships,
            BindingGenerations bindings,
            Clock clock) {
        this.accountIdentityQuery = accountIdentityQuery;
        this.membershipQuery = membershipQuery;
        this.gitProviderRegistry = gitProviderRegistry;
        this.connectionRepository = connectionRepository;
        this.participantConsentRepository = participantConsentRepository;
        this.monitoredChannelRepository = monitoredChannelRepository;
        this.participantConsentService = participantConsentService;
        this.workspaceSummaryQuery = workspaceSummaryQuery;
        this.grants = grants;
        this.accounts = accounts;
        this.memberships = memberships;
        this.bindings = bindings;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public SlackUserPreferencesDTO listForAccount(long accountId) {
        long slackProviderId = slackProviderId();
        List<AccountIdentityQuery.IdentityView> links = accountIdentityQuery.activeLinksForAccount(accountId);
        Map<String, AccountIdentityQuery.IdentityView> slackLinksByTeam = slackLinksByTeam(links, slackProviderId);
        if (slackLinksByTeam.isEmpty()) {
            return new SlackUserPreferencesDTO(List.of());
        }

        Set<Long> workspaceIds = accessibleWorkspaceIds(accountId);
        if (workspaceIds.isEmpty()) {
            return new SlackUserPreferencesDTO(List.of());
        }

        List<SlackUserWorkspacePreferencesDTO> workspaces = workspaceIds.stream()
                .flatMap(workspaceId -> connectionRepository.findActive(workspaceId, IntegrationKind.SLACK).stream())
                .filter(connection -> hasText(connection.getInstanceKey()))
                .filter(connection -> slackLinksByTeam.containsKey(Objects.requireNonNull(connection.getInstanceKey())))
                .filter(connection -> workspaceIds.contains(connection.toRef().workspaceId()))
                .flatMap(connection -> {
                    String teamId = Objects.requireNonNull(connection.getInstanceKey());
                    return toDto(accountId, connection, Objects.requireNonNull(slackLinksByTeam.get(teamId)), null)
                            .stream();
                })
                .sorted(Comparator.comparing(SlackUserWorkspacePreferencesDTO::workspaceName))
                .toList();
        return new SlackUserPreferencesDTO(workspaces);
    }

    @Transactional
    public SlackUserWorkspacePreferencesDTO updateChannelMessagesAllowed(
            long workspaceId, long accountId, boolean channelMessagesAllowed) {
        OwnBinding own = ownBinding(workspaceId, accountId);
        String slackUserId = own.link().providerUserKey();
        Instant decidedAt = Instant.now();
        boolean recorded = channelMessagesAllowed
                ? participantConsentService.recordChannelMessageOptIn(workspaceId, own.teamId(), slackUserId, decidedAt)
                : participantConsentService.recordChannelMessageOptOut(
                        workspaceId, own.teamId(), slackUserId, accountId, decidedAt);
        // A choice made in Slack with a later time keeps its place, so the answer shows what is stored.
        boolean allowed = recorded
                ? channelMessagesAllowed
                : participantConsentService.channelMessagesAllowed(workspaceId, slackUserId);
        return requireDto(accountId, own, allowed);
    }

    /**
     * The owner grants the use of their personal context in the DMs of this Slack app (ADR 0161), under the terms they
     * read. It holds the guards that the mentor's capture holds, so an unlink, a departure or a disconnect commits
     * before the grant and refuses it, or after it and ends it.
     */
    @Transactional
    public SlackUserWorkspacePreferencesDTO grantPersonalContext(long workspaceId, long accountId, int termsVersion) {
        OwnBinding own = ownBinding(workspaceId, accountId);
        if (termsVersion != SlackPersonalContextGrant.TERMS_VERSION) {
            throw conflict("The terms changed. Reload Hephaestus to read the new terms.");
        }
        long connectionId = Objects.requireNonNull(own.connection().getId());
        require(accounts.holdLinked(accountId, slackProviderId(), own.link().providerUserKey(), own.teamId()));
        require(memberships.holdMember(workspaceId, accountId));
        if (!require(bindings.holdActive(workspaceId, connectionId)).teamId().equals(own.teamId())) {
            throw notFound("Slack is not connected for this workspace.");
        }
        var _ = grants.grant(
                workspaceId,
                accountId,
                connectionId,
                own.teamId(),
                own.link().providerUserKey(),
                termsVersion,
                clock.instant());
        return requireDto(accountId, own, null);
    }

    /** The owner ends their grant; a repeat changes nothing. */
    @Transactional
    public SlackUserWorkspacePreferencesDTO revokePersonalContext(long workspaceId, long accountId) {
        OwnBinding own = ownBinding(workspaceId, accountId);
        var _ = grants.revoke(
                workspaceId, accountId, Objects.requireNonNull(own.connection().getId()), clock.instant());
        return requireDto(accountId, own, null);
    }

    /** The workspace's active Slack connection and the account's Slack link for its team. */
    private record OwnBinding(Connection connection, String teamId, AccountIdentityQuery.IdentityView link) {}

    private OwnBinding ownBinding(long workspaceId, long accountId) {
        Connection connection = connectionRepository
                .findActive(workspaceId, IntegrationKind.SLACK)
                .filter(found -> hasText(found.getInstanceKey()))
                .orElseThrow(() -> notFound("Slack is not connected for this workspace."));
        String teamId = Objects.requireNonNull(connection.getInstanceKey());
        long slackProviderId = slackProviderId();
        var link = accountIdentityQuery.activeLinksForAccount(accountId).stream()
                .filter(found -> Objects.equals(found.providerId(), slackProviderId))
                .filter(found -> Objects.equals(found.teamKey(), teamId))
                .filter(found -> hasText(found.providerUserKey()))
                .findFirst()
                .orElseThrow(() -> notFound("Slack account is not linked for this workspace."));
        return new OwnBinding(connection, teamId, link);
    }

    private static <T> T require(Hold<T> hold) {
        return switch (hold) {
            case Hold.Held<T>(var value) -> value;
            case Hold.Missing<T> _ -> throw notFound("Slack is not available to your account in this workspace.");
            case Hold.Busy<T> _ -> throw conflict("Your account or this workspace is changing. Try again.");
        };
    }

    private SlackUserWorkspacePreferencesDTO requireDto(
            long accountId, OwnBinding own, @Nullable Boolean channelMessagesAllowed) {
        return toDto(accountId, own.connection(), own.link(), channelMessagesAllowed)
                .orElseThrow(() -> notFound("Workspace is not available."));
    }

    private Map<String, AccountIdentityQuery.IdentityView> slackLinksByTeam(
            List<AccountIdentityQuery.IdentityView> links, long slackProviderId) {
        return links.stream()
                .filter(link -> Objects.equals(link.providerId(), slackProviderId))
                .filter(link -> hasText(link.teamKey()))
                .collect(Collectors.toMap(
                        link -> Objects.requireNonNull(link.teamKey()),
                        Function.identity(),
                        (first, ignored) -> first,
                        LinkedHashMap::new));
    }

    private Set<Long> accessibleWorkspaceIds(long accountId) {
        return membershipQuery.membershipsForAccount(accountId).stream()
                .map(AccountMembershipQuery.MembershipView::workspaceId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    private Optional<SlackUserWorkspacePreferencesDTO> toDto(
            long accountId,
            Connection connection,
            AccountIdentityQuery.IdentityView slackLink,
            @Nullable Boolean channelMessagesAllowed) {
        long workspaceId = connection.toRef().workspaceId();
        return workspaceSummaryQuery
                .findById(workspaceId)
                .map(workspace -> toDto(accountId, connection, slackLink, channelMessagesAllowed, workspace));
    }

    private SlackUserWorkspacePreferencesDTO toDto(
            long accountId,
            Connection connection,
            AccountIdentityQuery.IdentityView slackLink,
            @Nullable Boolean channelMessagesAllowed,
            WorkspaceSummaryQuery.WorkspaceSummary workspace) {
        long workspaceId = workspace.id();
        String slackUserId = slackLink.providerUserKey();
        boolean allowed = channelMessagesAllowed != null
                ? channelMessagesAllowed
                : !participantConsentRepository.existsByWorkspaceIdAndSlackUserIdAndIngestionOptedOutTrue(
                        workspaceId, slackUserId);
        return new SlackUserWorkspacePreferencesDTO(
                workspace.slug(),
                workspace.displayName(),
                Objects.requireNonNull(connection.getInstanceKey()),
                connection.getDisplayName(),
                allowed,
                monitoredChannelRepository.countByWorkspaceIdAndConsentState(workspaceId, ConsentState.ACTIVE),
                personalContext(workspaceId, accountId, connection, slackUserId));
    }

    private SlackPersonalContextDTO personalContext(
            long workspaceId, long accountId, Connection connection, String slackUserId) {
        int terms = SlackPersonalContextGrant.TERMS_VERSION;
        var active = grants.findByWorkspaceIdAndAccountIdAndConnectionId(
                        workspaceId, accountId, Objects.requireNonNull(connection.getId()))
                .filter(grant -> grant.getRevokedAt() == null
                        && grant.getTermsVersion() == terms
                        && grant.getTeamId().equals(connection.getInstanceKey())
                        && grant.getSlackUserId().equals(slackUserId));
        return new SlackPersonalContextDTO(
                active.isPresent(),
                active.map(SlackPersonalContextGrant::getGrantedAt).orElse(null),
                terms);
    }

    private long slackProviderId() {
        return gitProviderRegistry.resolveProviderId("SLACK", SLACK_SERVER_URL);
    }

    private static boolean hasText(@Nullable String value) {
        return value != null && !value.isBlank();
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    private static ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }
}
