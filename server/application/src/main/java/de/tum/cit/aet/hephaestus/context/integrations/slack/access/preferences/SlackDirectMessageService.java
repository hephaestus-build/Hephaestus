package de.tum.cit.aet.hephaestus.context.integrations.slack.access.preferences;

import de.tum.cit.aet.hephaestus.accounts.account.authority.spi.AccountGenerations;
import de.tum.cit.aet.hephaestus.accounts.account.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.domain.SlackDirectMessageGrants;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authority.spi.AuthorityGenerations;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authority.spi.BindingGenerations;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Permission to start a conversation with the person who owns the linked Slack account. */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
public class SlackDirectMessageService {
    private final MessageTeams teams;
    private final AccountIdentityQuery identities;
    private final GitProviderRegistry providers;
    private final SlackDirectMessageGrants grants;
    private final AccountGenerations accounts;
    private final AuthorityGenerations memberships;
    private final BindingGenerations bindings;

    @Transactional
    public void grant(long workspaceId, long accountId, @Nullable String bindingRevision) {
        OwnBinding own = ownBinding(workspaceId, accountId);
        long generation = require(accounts.holdLinked(accountId, own.serverId(), own.slackUserId(), own.teamId()));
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
        grants.grant(workspaceId, accountId, own.connectionId(), own.slackUserId());
    }

    @Transactional
    public void revoke(long workspaceId, long accountId) {
        grants.revokeMember(workspaceId, accountId);
    }

    /** The workspace's active Slack connection and the account's Slack link for its team. */
    private record OwnBinding(
            long connectionId, long serverId, String teamId, String slackUserId, List<String> connectedUsers) {}

    private OwnBinding ownBinding(long workspaceId, long accountId) {
        var team =
                teams.findActive(workspaceId).orElseThrow(() -> notFound("Slack is not connected for this workspace."));
        String teamId = team.teamId();
        long serverId = providers.resolveServerId("SLACK", SlackUserPreferencesService.SLACK_SERVER_URL);
        var users = identities.activeLinksForAccount(accountId).stream()
                .filter(found -> Objects.equals(found.serverId(), serverId))
                .filter(found -> Objects.equals(found.providerTeamId(), teamId))
                .map(AccountIdentityQuery.IdentityView::providerUserKey)
                .filter(key -> !key.isBlank())
                .distinct()
                .toList();
        if (users.size() != 1) throw notFound("Slack account is not linked for this workspace.");
        return new OwnBinding(
                team.connection().connectionId(),
                serverId,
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
