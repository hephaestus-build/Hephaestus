package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery.LinkedAccount;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Server;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MembershipPageQuery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAiChoices;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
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
    private final MembershipPageQuery members;
    private final Removals removals;
    private final OutlineOriginPolicy origins;
    private final Clock clock;
    private final Outline sources;
    private final PersonAiChoices choices;
    private final OutlineDocumentRepository documents;

    /** Only for rows that passed the selected listing check. A missing row is never permission. */
    public Set<Long> permitted(Server source, Collection<Long> selected) {
        var serverId = source.serverId();
        if (selected.isEmpty() || serverId == null || !source.active()) return Set.of();
        var byDocument = new HashMap<Long, List<PersonCopyIdentity>>();
        var writers = new HashSet<PersonCopyIdentity>();
        for (var access : documents.writers(source.workspaceId(), source.connectionId(), selected)) {
            var people = access.subjects().stream()
                    .map(id -> new PersonCopyIdentity("OUTLINE", serverId, id, source.teamId()))
                    .toList();
            writers.addAll(people);
            byDocument.put(access.id(), people);
        }
        var allowed = choices.permittedWriters(writers);
        byDocument.values().removeIf(people -> !allowed.containsAll(people));
        return Set.copyOf(byDocument.keySet());
    }

    public Set<String> permittedSubjects(Server source, Collection<String> subjects) {
        var serverId = source.serverId();
        if (subjects.isEmpty() || serverId == null || !source.active()) return Set.of();
        var people = subjects.stream()
                .distinct()
                .map(subject -> new PersonCopyIdentity("OUTLINE", serverId, subject, source.teamId()))
                .toList();
        return choices.permittedWriters(people).stream()
                .map(PersonCopyIdentity::subject)
                .collect(Collectors.toUnmodifiableSet());
    }

    public Map<String, LinkedAccount> links(Server server, Collection<String> subjects) {
        var url = server.serverUrl();
        if (subjects.isEmpty() || url == null) return Map.of();
        return Optional.ofNullable(server.serverId())
                .map(provider -> identities.activeLinks(provider, subjects, server.providerTeamId()))
                .orElseGet(Map::of);
    }

    public Map<String, Long> accounts(Server server, Collection<String> subjects) {
        return links(server, subjects).entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(
                        Entry::getKey, entry -> entry.getValue().accountId()));
    }

    public Set<String> teamSubjects(Server server, Collection<String> subjects, Set<Long> accounts) {
        if (accounts.isEmpty()) return Set.of();
        return accounts(server, subjects).entrySet().stream()
                .filter(row -> accounts.contains(row.getValue()))
                .map(Entry::getKey)
                .collect(Collectors.toSet());
    }

    public record Reader(
            List<String> subjects,
            List<Long> links,
            Instant since,
            Instant now,
            long lifecycle,
            long credential,
            long sharedItem) {
        public Reader(
                List<String> subjects, List<Long> links, Instant since, Instant now, long lifecycle, long credential) {
            this(subjects, links, since, now, lifecycle, credential, 0);
        }
    }

    private Optional<Outline.Access> current(long workspaceId, Server server) {
        String url = server.serverUrl();
        if (!server.active()
                || server.workspaceId() != workspaceId
                || server.providerTeamId().isBlank()
                || url == null
                || !origins.allows(url)) return Optional.empty();
        return sources.access(workspaceId, server.connectionId())
                .filter(current -> ServerAddress.same(current.serverUrl(), url)
                        && current.teamId().equals(server.providerTeamId())
                        && sources.accepts(current, Outline.Check.CURRENT));
    }

    /** PartReads verifies the exact destination and projection before and after the read. */
    public Optional<Reader> shared(long workspaceId, Server server, long item) {
        if (item <= 0) return Optional.empty();
        var now = clock.instant();
        return current(workspaceId, server)
                .map(access -> new Reader(
                        List.of(),
                        List.of(),
                        now.minus(MAX_AGE),
                        now,
                        access.grant().lifecycleGeneration(),
                        access.grant().credentialGeneration(),
                        item));
    }

    public Optional<Reader> viewer(long workspaceId, long accountId, Server server) {
        if (accountId <= 0 || !members.isCurrentMember(workspaceId, accountId)) return Optional.empty();
        var grant = current(workspaceId, server);
        if (grant.isEmpty()) return Optional.empty();
        var epoch = grant.get().grant();
        var team = grant.get().teamId();
        var provider = Optional.ofNullable(server.serverId());
        if (provider.isEmpty()) return Optional.empty();
        var active = identities.activeLinksForAccount(accountId);
        var candidates = active.stream()
                .filter(link -> provider.get().equals(link.serverId()) && team.equals(link.providerTeamId()))
                .map(AccountIdentityQuery.IdentityView::providerUserKey)
                .filter(subject -> !subject.isBlank())
                .distinct()
                .toList();
        var owners = identities.resolveActiveAccountIds(provider.get(), candidates, team);
        var subjects = candidates.stream()
                .filter(subject -> Long.valueOf(accountId).equals(owners.get(subject)))
                .toList();
        // This checks the linked subjects as well as the account, including restrictions on other links.
        if (!removals.removedAccounts(Set.of(accountId)).isEmpty()) return Optional.empty();
        var links = active.stream()
                .filter(link -> provider.get().equals(link.serverId())
                        && team.equals(link.providerTeamId())
                        && subjects.contains(link.providerUserKey()))
                .map(AccountIdentityQuery.IdentityView::identityId)
                .toList();
        var now = clock.instant();
        return subjects.isEmpty()
                ? Optional.empty()
                : Optional.of(new Reader(
                        subjects,
                        links,
                        now.minus(MAX_AGE),
                        now,
                        epoch.lifecycleGeneration(),
                        epoch.credentialGeneration()));
    }
}
