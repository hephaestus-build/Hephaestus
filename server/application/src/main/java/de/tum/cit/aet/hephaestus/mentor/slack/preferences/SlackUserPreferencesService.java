package de.tum.cit.aet.hephaestus.mentor.slack.preferences;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackPersonalContextGrant;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackPersonalContextGrantRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackParticipantConsentService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.authority.spi.BindingGenerations;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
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

    /** A workspace's Slack connection as the preferences read it. */
    private record SlackBinding(
            long workspaceId,
            long connectionId,
            String teamId,
            @Nullable String displayName,
            boolean paused) {}

    /**
     * The Slack links that an account holds for one team.
     *
     * @param view the enabled link, else the newest disabled one; the personal context follows its Slack user
     * @param slackUserIds every Slack user of the team that the account holds, enabled or disabled, in a fixed order
     *     so that every writer locks them alike; turning message use off applies to all of them
     * @param connectedSlackUserIds the Slack users with an enabled link; turning message use on applies to these only
     */
    private record SlackLink(
            AccountIdentityQuery.IdentityView view, List<String> slackUserIds, List<String> connectedSlackUserIds) {
        String slackUserId() {
            return view.providerUserKey();
        }

        /** Whether the account has an enabled link in the team; a disconnect disables a link and leaves it there. */
        boolean connected() {
            return !connectedSlackUserIds.isEmpty();
        }
    }

    private final AccountIdentityQuery accountIdentityQuery;
    private final AccountMembershipQuery membershipQuery;
    private final GitProviderRegistry gitProviderRegistry;
    private final SlackParticipantConsentRepository participantConsentRepository;
    private final SlackMonitoredChannelRepository monitoredChannelRepository;
    private final SlackParticipantConsentService participantConsentService;
    private final WorkspaceSummaryQuery workspaceSummaryQuery;
    private final SlackPersonalContextGrantRepository grants;
    private final ConnectionQueries connectionQueries;
    private final BindingGenerations bindings;

    public SlackUserPreferencesService(
            AccountIdentityQuery accountIdentityQuery,
            AccountMembershipQuery membershipQuery,
            GitProviderRegistry gitProviderRegistry,
            SlackParticipantConsentRepository participantConsentRepository,
            SlackMonitoredChannelRepository monitoredChannelRepository,
            SlackParticipantConsentService participantConsentService,
            WorkspaceSummaryQuery workspaceSummaryQuery,
            SlackPersonalContextGrantRepository grants,
            ConnectionQueries connectionQueries,
            BindingGenerations bindings) {
        this.accountIdentityQuery = accountIdentityQuery;
        this.membershipQuery = membershipQuery;
        this.gitProviderRegistry = gitProviderRegistry;
        this.participantConsentRepository = participantConsentRepository;
        this.monitoredChannelRepository = monitoredChannelRepository;
        this.participantConsentService = participantConsentService;
        this.workspaceSummaryQuery = workspaceSummaryQuery;
        this.grants = grants;
        this.connectionQueries = connectionQueries;
        this.bindings = bindings;
    }

    @Transactional(readOnly = true)
    public SlackUserPreferencesDTO listForAccount(long accountId) {
        return preferencesOf(accountId);
    }

    private SlackUserPreferencesDTO preferencesOf(long accountId) {
        Map<String, SlackLink> slackLinksByTeam = slackLinksByTeam(accountId, slackProviderId());
        if (slackLinksByTeam.isEmpty()) {
            return new SlackUserPreferencesDTO(List.of());
        }

        Set<Long> workspaceIds = accessibleWorkspaceIds(accountId);
        if (workspaceIds.isEmpty()) {
            return new SlackUserPreferencesDTO(List.of());
        }

        List<SlackBinding> active = workspaceIds.stream()
                .flatMap(workspaceId -> activeBinding(workspaceId).stream())
                .filter(binding -> slackLinksByTeam.containsKey(binding.teamId()))
                .toList();
        Set<Long> listed = active.stream().map(SlackBinding::workspaceId).collect(Collectors.toSet());
        // A person can turn their grant off while an admin has paused Slack, so a paused workspace is listed for as
        // long as they hold one.
        List<SlackBinding> paused = workspaceIds.stream()
                .filter(workspaceId -> !listed.contains(workspaceId))
                .flatMap(workspaceId -> pausedWithGrant(accountId, workspaceId, slackLinksByTeam).stream())
                .toList();
        List<SlackUserWorkspacePreferencesDTO> workspaces = Stream.concat(active.stream(), paused.stream())
                .flatMap(binding ->
                        toDto(accountId, binding, Objects.requireNonNull(slackLinksByTeam.get(binding.teamId())), null)
                                .stream())
                .sorted(Comparator.comparing(SlackUserWorkspacePreferencesDTO::workspaceName))
                .toList();
        return new SlackUserPreferencesDTO(workspaces);
    }

    @Transactional
    public SlackUserWorkspacePreferencesDTO updateChannelMessagesAllowed(
            long workspaceId, long accountId, boolean channelMessagesAllowed) {
        SlackBinding binding =
                activeBinding(workspaceId).orElseThrow(() -> notFound("Slack is not connected for this workspace."));
        String requiredTeamId = binding.teamId();

        SlackLink slackLink = Optional.ofNullable(
                        slackLinksByTeam(accountId, slackProviderId()).get(requiredTeamId))
                .orElseThrow(() -> notFound("Slack account is not linked for this workspace."));
        // Allowing needs an enabled link and allows only the Slack users with one: a disabled link proves only that the
        // account once held that Slack user, so it can withdraw but never undo that user's own choice.
        if (channelMessagesAllowed && !slackLink.connected()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Connect Slack again to allow the use of your channel messages.");
        }

        // Only a choice that allows use must match the current connection. An opt-out never waits for it.
        if (channelMessagesAllowed) holdBinding(binding);

        Instant decidedAt = Instant.now();
        List<String> decided = new ArrayList<>();
        if (channelMessagesAllowed) {
            for (String slackUserId : slackLink.connectedSlackUserIds()) {
                if (participantConsentService.recordChannelMessageOptIn(
                        workspaceId, requiredTeamId, slackUserId, decidedAt)) decided.add(slackUserId);
            }
        } else {
            decided.addAll(participantConsentService.recordChannelMessageOptOut(
                    workspaceId, requiredTeamId, slackLink.slackUserIds(), accountId, decidedAt));
        }
        // A choice made in Slack with a later time keeps its place, so the answer shows what is stored.
        boolean allowed = slackLink.slackUserIds().stream()
                .anyMatch(slackUserId -> decided.contains(slackUserId)
                        ? channelMessagesAllowed
                        : participantConsentService.channelMessagesAllowed(workspaceId, slackUserId));
        return toDto(accountId, binding, slackLink, allowed).orElseThrow(() -> notFound("Workspace is not available."));
    }

    /** Holds the connection until the choice commits, so a disconnect or another team cannot take the choice over. */
    private void holdBinding(SlackBinding binding) {
        var held = bindings.holdActive(binding.workspaceId(), binding.connectionId());
        if (held instanceof Hold.Busy<?>) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The Slack connection is changing. Try again.");
        }
        if (!(held instanceof Hold.Held<BindingGenerations.ActiveBinding>(var current))
                || !binding.teamId().equals(current.teamId())) {
            throw notFound("Slack is not connected for this workspace.");
        }
    }

    /** The caller's preferences for one workspace of theirs. */
    @Transactional(readOnly = true)
    public SlackUserWorkspacePreferencesDTO forWorkspace(long accountId, String workspaceSlug) {
        return preferencesOf(accountId).workspaces().stream()
                .filter(workspace -> workspace.workspaceSlug().equals(workspaceSlug))
                .findFirst()
                .orElseThrow(() -> notFound("Slack is not available to your account in this workspace."));
    }

    /**
     * The account's Slack links for each team, with every Slack user of the team that the account holds. A person who
     * disconnected Slack, and maybe lost the Slack workspace too, still needs a way to withdraw the use of their
     * channel messages. A disabled link counts only while the account still holds its Slack user: no enabled link and
     * no newer link of another account names that user, so no one withdraws for another person.
     */
    private Map<String, SlackLink> slackLinksByTeam(long accountId, long slackProviderId) {
        Map<String, List<AccountIdentityQuery.IdentityView>> held = new LinkedHashMap<>();
        // linksForAccounts lists the oldest first.
        accountIdentityQuery.linksForAccounts(List.of(accountId)).getOrDefault(accountId, List.of()).reversed().stream()
                .filter(link -> isSlackLink(link, slackProviderId))
                .filter(link -> accountIdentityQuery
                        .resolveHolderAccountId(slackProviderId, link.providerUserKey(), link.teamKey())
                        .filter(holder -> holder == accountId)
                        .isPresent())
                .forEach(link -> held.computeIfAbsent(link.teamKey(), team -> new ArrayList<>())
                        .add(link));
        Map<String, List<AccountIdentityQuery.IdentityView>> enabled = new LinkedHashMap<>();
        accountIdentityQuery.activeLinksForAccount(accountId).stream()
                .filter(link -> isSlackLink(link, slackProviderId))
                .forEach(link -> enabled.computeIfAbsent(link.teamKey(), team -> new ArrayList<>())
                        .add(link));
        Map<String, SlackLink> byTeam = new LinkedHashMap<>();
        enabled.forEach((team, links) -> byTeam.put(
                team,
                new SlackLink(links.getFirst(), slackUserIds(links, held.get(team)), slackUserIds(links, List.of()))));
        held.forEach((team, links) -> byTeam.computeIfAbsent(
                team, ignored -> new SlackLink(links.getFirst(), slackUserIds(links, List.of()), List.of())));
        return byTeam;
    }

    private static List<String> slackUserIds(
            List<AccountIdentityQuery.IdentityView> links, @Nullable List<AccountIdentityQuery.IdentityView> more) {
        return Stream.concat(links.stream(), more == null ? Stream.empty() : more.stream())
                .map(AccountIdentityQuery.IdentityView::providerUserKey)
                .distinct()
                .sorted()
                .toList();
    }

    private static boolean isSlackLink(AccountIdentityQuery.IdentityView link, long slackProviderId) {
        return Objects.equals(link.providerId(), slackProviderId)
                && hasText(link.teamKey())
                && hasText(link.providerUserKey());
    }

    /** The workspace's SUSPENDED Slack connection that the account's current grant names, when the person is linked. */
    private List<SlackBinding> pausedWithGrant(
            long accountId, long workspaceId, Map<String, SlackLink> slackLinksByTeam) {
        int terms = SlackPersonalContextGrant.TERMS_VERSION;
        var granted = grants.findByWorkspaceIdAndAccountId(workspaceId, accountId).stream()
                .filter(grant -> grant.getRevokedAt() == null && grant.getTermsVersion() == terms)
                .filter(grant -> {
                    var link = slackLinksByTeam.get(grant.getTeamId());
                    return link != null && grant.getSlackUserId().equals(link.slackUserId());
                })
                .collect(Collectors.toMap(
                        SlackPersonalContextGrant::getConnectionId, SlackPersonalContextGrant::getTeamId));
        if (granted.isEmpty()) return List.of();
        return connectionQueries.findByWorkspaceId(workspaceId).stream()
                .filter(view -> view.kind() == IntegrationKind.SLACK && view.state() == IntegrationState.SUSPENDED)
                .filter(view ->
                        hasText(view.instanceKey()) && Objects.equals(view.instanceKey(), granted.get(view.id())))
                .map(view -> new SlackBinding(
                        workspaceId, view.id(), Objects.requireNonNull(view.instanceKey()), view.displayName(), true))
                .toList();
    }

    private Optional<SlackBinding> activeBinding(long workspaceId) {
        return connectionQueries
                .findReferenced(new IntegrationRef(IntegrationKind.SLACK, workspaceId, null))
                .filter(view -> view.state() == IntegrationState.ACTIVE && hasText(view.instanceKey()))
                .map(view -> new SlackBinding(
                        workspaceId, view.id(), Objects.requireNonNull(view.instanceKey()), view.displayName(), false));
    }

    private Set<Long> accessibleWorkspaceIds(long accountId) {
        return membershipQuery.membershipsForAccount(accountId).stream()
                .map(AccountMembershipQuery.MembershipView::workspaceId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    private Optional<SlackUserWorkspacePreferencesDTO> toDto(
            long accountId, SlackBinding binding, SlackLink slackLink, @Nullable Boolean channelMessagesAllowed) {
        return workspaceSummaryQuery
                .findById(binding.workspaceId())
                .map(workspace -> toDto(accountId, binding, slackLink, channelMessagesAllowed, workspace));
    }

    private SlackUserWorkspacePreferencesDTO toDto(
            long accountId,
            SlackBinding binding,
            SlackLink slackLink,
            @Nullable Boolean channelMessagesAllowed,
            WorkspaceSummaryQuery.WorkspaceSummary workspace) {
        long workspaceId = workspace.id();
        String slackUserId = slackLink.slackUserId();
        // The switch shows off only when no Slack user of the account in the team is in use: off is the claim that
        // must never be false.
        boolean allowed = channelMessagesAllowed != null
                ? channelMessagesAllowed
                : slackLink.slackUserIds().stream()
                        .anyMatch(user ->
                                !participantConsentRepository.existsByWorkspaceIdAndSlackUserIdAndIngestionOptedOutTrue(
                                        workspaceId, user));
        String teamId = binding.teamId();
        return new SlackUserWorkspacePreferencesDTO(
                workspace.slug(),
                workspace.displayName(),
                teamId,
                binding.displayName(),
                allowed,
                monitoredChannelRepository.countByWorkspaceIdAndSlackTeamIdAndConsentState(
                        workspaceId, teamId, ConsentState.ACTIVE),
                personalContext(binding, accountId, slackUserId),
                binding.paused(),
                slackLink.connected());
    }

    private SlackPersonalContextDTO personalContext(SlackBinding binding, long accountId, String slackUserId) {
        int terms = SlackPersonalContextGrant.TERMS_VERSION;
        var active = grants.findByWorkspaceIdAndAccountId(binding.workspaceId(), accountId).stream()
                .filter(grant -> grant.getRevokedAt() == null
                        && grant.getTermsVersion() == terms
                        && grant.getTeamId().equals(binding.teamId())
                        && grant.getSlackUserId().equals(slackUserId)
                        && grant.getConnectionId() == binding.connectionId())
                .findFirst();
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

    private static ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }
}
