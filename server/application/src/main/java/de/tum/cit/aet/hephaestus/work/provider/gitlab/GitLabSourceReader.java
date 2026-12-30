package de.tum.cit.aet.hephaestus.work.provider.gitlab;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.people.People;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Access;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Entry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Section;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.IssueContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemQueryRepository.WorkFacts;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.SourceOperationManifest;
import de.tum.cit.aet.hephaestus.work.spi.SourceOperationManifest.Proof;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@RequiredArgsConstructor
class GitLabSourceReader implements SourceOperationManifest.Reader {
    private final GitLabWorkRepository work;
    private final ActiveConnections connections;
    private final IdentityProviderLookup providers;
    private final RepositoryReadAccess readers;
    private final ScmItemSourceAccess permissions;
    private final PersonIdentityResolver identities;
    private final People people;
    private final Removals removals;
    private final ScmItemService items;
    private final ScmItemAccess rows;
    private final Clock clock;
    private final ObjectMapper mapper;

    private record Admission(GitLabWorkRepository.Origin origin, WorkFacts current, Proof proof) {}

    @Override
    @Transactional(readOnly = true)
    public Optional<Proof> authorize(Access access, ItemRef item, String revision) {
        return admit(access, item, revision).map(Admission::proof);
    }

    private Optional<Admission> admit(Access access, ItemRef item, String revision) {
        Long connection = item.connectionId();
        Long source = item.sourceId();
        long workspace = item.workspaceId();
        if (connection == null
                || source == null
                || access.workspaceId() != workspace
                || !IntegrationKind.GITLAB.name().equals(item.sourceTool())
                || !(access.ownerKind().equals("calibration")
                        ? access.audience().equals("OPERATIONAL")
                        : access.audience().equals("PERSONAL"))
                || access.accountId() <= 0
                || !(item.kind().equals(ScmItemEvents.PULL_REQUEST)
                        || item.kind().equals(ScmItemEvents.ISSUE))) return Optional.empty();
        var active = connections
                .findActive(workspace, connection)
                .filter(row -> row.connectionId() == connection && row.kind().equals(IntegrationKind.GITLAB))
                .orElse(null);
        if (active == null || active.origin() == null) return Optional.empty();
        var origin = work.origin(
                        workspace,
                        item.itemId(),
                        connection,
                        source,
                        item.kind().value())
                .orElse(null);
        if (origin == null
                || providers
                        .findById(origin.providerId())
                        .filter(provider -> provider.type() == IdentityProviderType.GITLAB
                                && ScmOrigin.same(provider.serverUrl(), active.origin()))
                        .isEmpty()) return Optional.empty();
        var grant = readers.proof(
                        workspace,
                        connection,
                        origin.repositoryId(),
                        access.accountId(),
                        Set.of(item.kind().equals(ScmItemEvents.ISSUE) ? Feature.ISSUES : Feature.CHANGES))
                .filter(proof -> proof.expiresAt().isAfter(clock.instant()))
                .orElse(null);
        var purpose = access.ownerKind().equals("mentor")
                ? SourceUsePurpose.CONVERSATIONAL_MENTORING
                : SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW;
        if (grant == null || !permissions.permits(item, purpose)) return Optional.empty();
        var identity = new PersonIdentity(origin.providerId(), Long.toString(origin.authorId()), null);
        var author = identities
                .accountFor(identity)
                .flatMap(people::find)
                .filter(person -> person.active() && person.aiChoice() == AiChoice.CLOUD && person.aiChoiceAt() != null)
                .orElse(null);
        if (author == null
                || removals.isRemoved(identity.providerId(), identity.subject(), null)
                || !removals.removedAccounts(List.of(author.id())).isEmpty()
                || items.currentVersion(item)
                        .filter(version -> version.value().equals(revision))
                        .isEmpty()) return Optional.empty();
        var current = rows.work(item.kind(), source).orElse(null);
        if (current == null
                || current.getDeleted()
                || current.getTitle() == null
                || current.getTitle().isBlank()
                || current.getTitle().length() > 4096) return Optional.empty();
        String occurrence = ScmVersion.ofContentDigest(
                        item.toString(),
                        revision,
                        current.getHeadRefName(),
                        origin.toString(),
                        active.origin(),
                        Long.toString(active.fencingToken().lifecycleGeneration()),
                        Long.toString(active.fencingToken().credentialGeneration()),
                        Long.toString(active.version()),
                        Long.toString(author.id()),
                        String.valueOf(author.aiChoiceAt()),
                        purpose.name())
                .value();
        return Optional.of(new Admission(
                origin,
                current,
                new Proof(
                        grant.expiresAt(), List.of(grant.dependency(), occurrence), List.of(author.id()), occurrence)));
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Section> read(Access access, ItemSnapshot pinned) {
        var item = pinned.item();
        var revision = pinned.version().value();
        var admitted = admit(access, item, revision).orElse(null);
        if (admitted == null) return List.of();
        var current = admitted.current();
        var origin = admitted.origin();
        boolean merge = item.kind().equals(ScmItemEvents.PULL_REQUEST);
        var kind = merge ? PullRequestContentSource.CORE : IssueContentSource.CORE;
        String key = ScmVersion.ofContentDigest("gitlab", item.toString(), origin.toString())
                .value();
        var record = mapper.createObjectNode();
        record.put("title", current.getTitle());
        record.put("body", current.getBody());
        record.put("repository", origin.repository());
        record.put("repositoryId", origin.projectId());
        record.put("number", origin.iid());
        record.put("nativeId", origin.nativeId());
        if (merge) {
            var parsed = ScmVersion.parse(pinned.version()).orElse(null);
            if (parsed == null
                    || !parsed.head().equals(current.getHeadRefOid())
                    || !parsed.base().equals(current.getBaseRefOid())) return List.of();
            record.put("headBranch", current.getHeadRefName());
            record.put("base", parsed.base());
            record.put("commit_sha", parsed.head());
        }
        List<Entry> entries = new ArrayList<>();
        entries.add(new Entry(
                ScmVersion.ofContentDigest(key, "record").value(),
                revision,
                "item/record.json",
                mapper.writeValueAsString(record),
                null,
                null,
                null,
                List.of(),
                kind,
                null,
                List.of()));
        String body = current.getBody();
        if (body != null && !body.isBlank())
            entries.add(new Entry(
                    ScmVersion.ofContentDigest(key, "description").value(),
                    revision,
                    "item/description.md",
                    body,
                    null,
                    null,
                    null,
                    List.of(),
                    kind,
                    null,
                    List.of()));
        return List.of(new Section("record", "complete", entries, List.of()));
    }
}
