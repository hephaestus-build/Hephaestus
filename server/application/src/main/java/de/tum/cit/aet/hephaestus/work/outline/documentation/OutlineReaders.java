package de.tum.cit.aet.hephaestus.work.outline.documentation;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Server;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipPageQuery;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** A link supplies candidate subjects. Only a current listing by that subject proves a document read. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class OutlineReaders {
    // The regular catalog interval is six hours. A missed renewal must close reads.
    public static final Duration MAX_AGE = Duration.ofHours(8);
    private final AccountIdentityQuery identities;
    private final GitProviderRegistry providers;
    private final MembershipPageQuery members;
    private final Removals removals;
    private final OutlineOriginPolicy origins;
    private final Clock clock;
    private final Outline sources;

    public record Reader(List<String> subjects, Instant since, Instant now, long lifecycle, long credential) {}

    public Optional<Reader> viewer(long workspaceId, long accountId, Server server) {
        String url = server.serverUrl();
        String team = server.providerTeamId();
        if (accountId <= 0
                || !server.active()
                || server.workspaceId() != workspaceId
                || team.isBlank()
                || url == null
                || !origins.allows(url)
                || !members.isCurrentMember(workspaceId, accountId)
                || !removals.removedAccounts(Set.of(accountId)).isEmpty()) return Optional.empty();
        var grant = sources.access(workspaceId)
                .filter(current -> current.connectionId() == server.connectionId()
                        && current.workspaceId() == workspaceId
                        && current.serverUrl().equals(url)
                        && current.teamId().equals(team)
                        && sources.accepts(current, Outline.Check.CURRENT));
        if (grant.isEmpty()) return Optional.empty();
        var epoch = grant.get().grant();
        var provider = providers.findProviderId("OUTLINE", url);
        if (provider.isEmpty()) return Optional.empty();
        var subjects = identities.activeLinksForAccount(accountId).stream()
                .filter(link -> provider.get().equals(link.providerId()) && team.equals(link.providerTeamId()))
                .map(AccountIdentityQuery.IdentityView::providerUserKey)
                .filter(subject -> !subject.isBlank() && !removals.isRemoved(provider.get(), subject, team))
                .filter(subject -> identities
                        .resolveActiveAccountId(provider.get(), subject, team)
                        .filter(id -> id == accountId)
                        .isPresent())
                .distinct()
                .toList();
        var now = clock.instant();
        return subjects.isEmpty()
                ? Optional.empty()
                : Optional.of(new Reader(
                        subjects, now.minus(MAX_AGE), now, epoch.lifecycleGeneration(), epoch.credentialGeneration()));
    }
}
