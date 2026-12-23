package de.tum.cit.aet.hephaestus.mentor.slack.preferences;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.authority.spi.AccountGenerations;
import de.tum.cit.aet.hephaestus.accounts.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackPersonalContextGrant;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackPersonalContextGrantRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.authority.spi.AuthorityGenerations;
import de.tum.cit.aet.hephaestus.workspaces.authority.spi.BindingGenerations;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * The owner's grant of ADR 0161 to use their personal context in the direct messages of a workspace's Slack app. The
 * grant is written while the guards that the mentor's capture holds are held, so an unlink, a departure or a disconnect
 * either commits first and refuses it, or commits after it and ends it.
 */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
public class SlackPersonalContextService {
    private final ConnectionQueries connections;
    private final AccountIdentityQuery identities;
    private final GitProviderRegistry providers;
    private final SlackPersonalContextGrantRepository grants;
    private final AccountGenerations accounts;
    private final AuthorityGenerations memberships;
    private final BindingGenerations bindings;
    private final Clock clock;

    /** Grants under the terms that the owner read; a repeat while the grant is active changes nothing. */
    @Transactional
    public void grant(long workspaceId, long accountId, int termsVersion, @Nullable String bindingRevision) {
        OwnBinding own = ownBinding(workspaceId, accountId);
        if (termsVersion != SlackPersonalContextGrant.TERMS_VERSION) {
            throw conflict("The terms changed. Reload Hephaestus to read the new terms.");
        }
        long generation = require(accounts.holdLinked(accountId, own.providerId(), own.slackUserId(), own.teamId()));
        require(memberships.holdMember(workspaceId, accountId));
        var current = require(bindings.holdActive(workspaceId, own.connectionId()));
        if (!current.teamId().equals(own.teamId()) || !own.equals(ownBinding(workspaceId, accountId))) {
            throw SlackBindingRevision.changed();
        }
        SlackBindingRevision.requireCurrent(
                bindingRevision,
                SlackBindingRevision.of(
                        workspaceId,
                        own.connectionId(),
                        current,
                        accountId,
                        generation,
                        own.slackUserId(),
                        own.connectedUsers()));
        // A repeat while the grant is active changes no value, but the upsert still locks the row, so a reader at that
        // moment gets Busy and asks again.
        var _ = grants.grant(
                new SlackPersonalContextGrantRepository.NewGrant(
                        workspaceId, accountId, own.connectionId(), own.teamId(), own.slackUserId()),
                termsVersion,
                clock.instant());
    }

    /**
     * The owner ends their grant, whatever the state of the Slack connection: a revocation never waits for a
     * connection. A repeat changes nothing.
     */
    @Transactional
    public void revoke(long workspaceId, long accountId) {
        var _ = grants.revokeMember(workspaceId, accountId, clock.instant());
    }

    /** The workspace's active Slack connection and the account's Slack link for its team. */
    private record OwnBinding(
            long connectionId, long providerId, String teamId, String slackUserId, List<String> connectedUsers) {}

    private OwnBinding ownBinding(long workspaceId, long accountId) {
        var connection = connections
                .findActive(workspaceId, IntegrationKind.SLACK)
                .orElseThrow(() -> notFound("Slack is not connected for this workspace."));
        String teamId = connection.config() instanceof SlackConfig slack ? slack.teamId() : null;
        if (teamId == null) {
            throw notFound("Slack is not connected for this workspace.");
        }
        long providerId = providers.resolveProviderId("SLACK", SlackUserPreferencesService.SLACK_SERVER_URL);
        var users = identities.activeLinksForAccount(accountId).stream()
                .filter(found -> Objects.equals(found.providerId(), providerId))
                .filter(found -> Objects.equals(found.providerTeamId(), teamId))
                .map(AccountIdentityQuery.IdentityView::providerUserKey)
                .filter(key -> !key.isBlank())
                .distinct()
                .toList();
        if (users.isEmpty()) throw notFound("Slack account is not linked for this workspace.");
        return new OwnBinding(
                connection.id(),
                providerId,
                teamId,
                users.getFirst(),
                users.stream().sorted().toList());
    }

    private static <T> T require(Hold<T> hold) {
        return switch (hold) {
            case Hold.Held<T>(var value) -> value;
            case Hold.Missing<T> _ -> throw notFound("Slack is not available to your account in this workspace.");
            case Hold.Busy<T> _ -> throw conflict("Your account or this workspace is changing. Try again.");
        };
    }

    private static ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
