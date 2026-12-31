package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.people.People;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.work.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Access;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeDiscussion;
import de.tum.cit.aet.hephaestus.work.integrations.scm.CommentErasure;
import de.tum.cit.aet.hephaestus.work.integrations.scm.IssueDetails;
import de.tum.cit.aet.hephaestus.work.integrations.scm.LinkedIssues;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemQueryRepository.WorkFacts;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.SourceOperationManifest.Proof;
import de.tum.cit.aet.hephaestus.work.spi.SourceOperationManifest.Standing;
import java.time.Clock;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** What GitLab work says now, with the proof that this reader may have it. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@RequiredArgsConstructor
class GitLabActivity {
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
    private final GitLabChanges changes;

    /**
     * @param author who wrote the title and the description
     * @param token the connection that this snapshot was admitted on
     * @param standing what the access of the reader rests on, whatever the version of the work is now
     * @param merge null for an issue
     * @param issue null for a merge request
     */
    record Snapshot(
            GitLabWorkRepository.Origin origin,
            WorkFacts current,
            PersonIdentity author,
            Proof proof,
            String grant,
            GitLabChanges.Life life,
            ConnectionFencingToken token,
            Standing standing,
            @Nullable Merge merge,
            IssueDetails.@Nullable Read issue) {}

    /**
     * @param checks the jobs of the pipeline that ran for the head, or null when none were read
     * @param changeAuthors the people of the commits in a stable order, or null when this purpose may not read the change
     * @param issues null when this purpose may not read linked issues
     */
    record Merge(
            ChangeDiscussion.Said said,
            @Nullable HeadCheckRuns checks,
            @Nullable List<PersonIdentity> changeAuthors,
            LinkedIssues.@Nullable Linked issues) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<Standing> standing(Access access, ItemRef item) {
        return items.currentVersion(item)
                .flatMap(version -> admitted(access, item, version.value()))
                .map(Snapshot::standing);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<Snapshot> read(Access access, ItemRef item, String revision) {
        return admitted(access, item, revision);
    }

    private Optional<Snapshot> admitted(Access access, ItemRef item, String revision) {
        Long connection = item.connectionId();
        Long source = item.sourceId();
        long workspace = item.workspaceId();
        if (connection == null
                || source == null
                || access.workspaceId() != workspace
                || !IntegrationKind.GITLAB.name().equals(item.sourceTool())
                || !access.isForItsPerson()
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
        boolean issue = item.kind().equals(ScmItemEvents.ISSUE);
        var grant = readers.proof(
                        workspace,
                        connection,
                        origin.repositoryId(),
                        access.accountId(),
                        Set.of(issue ? Feature.ISSUES : Feature.CHANGES))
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
                // The AI choice of the author is in the rule above. Which model may read the work is the model route's.
                .filter(People.AccountView::active)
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
        var life = changes.life(source).orElse(null);
        if (life == null) return Optional.empty();
        Merge merge = null;
        boolean code = false;
        boolean issues = false;
        var accounts = new TreeSet<Long>(List.of(author.id()));
        var dependencies = new LinkedHashSet<String>();
        dependencies.add(SourceDependencies.writer(identity));
        var provider =
                new IdentityProviderLookup.Provider(origin.providerId(), IdentityProviderType.GITLAB, active.origin());
        IssueDetails.Read details = null;
        ChangeDiscussion.Said said;
        var writers = new LinkedHashSet<PersonIdentity>();
        if (issue) {
            details = changes.issue(source, provider, purpose).orElse(null);
            if (details == null) return Optional.empty();
            said = details.said();
        } else {
            // GitLab can show a merge request to a person who may not read the code. Its checks run on that code.
            code = readers.proof(
                            workspace,
                            connection,
                            origin.repositoryId(),
                            access.accountId(),
                            Set.of(Feature.CHANGES, Feature.FILES))
                    .isPresent();
            // A project can show its merge requests to a person and keep its issues from them.
            issues = readers.proof(
                            workspace, connection, origin.repositoryId(), access.accountId(), Set.of(Feature.ISSUES))
                    .isPresent();
            merge = changes.read(item, source, revision, provider, purpose, issues, code)
                    .orElse(null);
            if (merge == null) return Optional.empty();
            said = merge.said();
            if (merge.changeAuthors() != null) writers.addAll(merge.changeAuthors());
            var linked = merge.issues();
            if (linked != null) {
                writers.addAll(linked.writers());
                for (var id : linked.related()) dependencies.add(SourceDependencies.item(workspace, id));
            }
        }
        if (said != null) {
            writers.addAll(said.writers());
            for (var id : said.related()) dependencies.add(SourceDependencies.item(workspace, id));
            for (var comment : said.inline())
                dependencies.add(CommentErasure.key(workspace, item.itemId(), comment.nativeId()));
            for (var comment : said.general())
                dependencies.add(CommentErasure.generalKey(workspace, item.itemId(), comment.nativeId()));
        }
        for (var writer : writers) {
            dependencies.add(SourceDependencies.writer(writer));
            identities.accountFor(writer).ifPresent(accounts::add);
        }
        var views = people.findAll(accounts);
        for (var id : accounts) {
            var view = views.get(id);
            if (view == null || view.erased()) return Optional.empty();
            dependencies.add(ScmVersion.ofContentDigest(
                            id.toString(), String.valueOf(view.aiChoice()), String.valueOf(view.aiChoiceAt()))
                    .value());
        }
        // The place decides who may read. What people said and what the checks found go on changing after a copy.
        String place = ScmVersion.ofContentDigest(
                        item.toString(),
                        revision,
                        current.getHeadRefName(),
                        origin.toString(),
                        active.origin(),
                        Long.toString(active.fencingToken().lifecycleGeneration()),
                        Long.toString(active.fencingToken().credentialGeneration()),
                        merge == null ? null : Boolean.toString(merge.changeAuthors() != null),
                        purpose.name())
                .value();
        dependencies.add(place);
        var content = new CanonicalDigest();
        dependencies.forEach(content::add);
        content.add(changes.digest(life));
        if (merge != null) content.add(changes.digest(merge));
        if (details != null) content.add(changes.digest(details));
        String standing = ScmVersion.ofContentDigest(
                        // A copy holds the code and the linked issues only for a reader who may see them.
                        "gitlab.standing",
                        Boolean.toString(code),
                        Boolean.toString(issues),
                        Long.toString(connection),
                        active.origin(),
                        Long.toString(active.fencingToken().lifecycleGeneration()),
                        Long.toString(origin.repositoryId()))
                .value();
        return Optional.of(new Snapshot(
                origin,
                current,
                identity,
                new Proof(grant.expiresAt(), List.copyOf(dependencies), List.copyOf(accounts), content.hex()),
                grant.dependency(),
                life,
                active.fencingToken(),
                new Standing(grant.expiresAt(), standing),
                merge,
                details));
    }

    boolean readsRepository() {
        return changes.readsRepository();
    }
}
