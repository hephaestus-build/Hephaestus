package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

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
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Access;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeDiscussion;
import de.tum.cit.aet.hephaestus.work.integrations.scm.CommentErasure;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.RepositoryTreeContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemQueryRepository.WorkFacts;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.SourceOperationManifest.Proof;
import de.tum.cit.aet.hephaestus.work.spi.SourceReadAudience;
import java.time.Clock;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** What GitLab work says now, with the proof that this reader may have it. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@RequiredArgsConstructor
class GitLabActivity {
    /** A manual job waits for a person, not for the pipeline, so its state is a result. */
    private static final Set<String> ENDED = Set.of("SUCCESS", "FAILED", "CANCELED", "SKIPPED", "MANUAL");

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
    private final PullRequestRepository pulls;
    private final ChangeDiscussion discussions;
    private final ClasspathSourceCatalogRegistry catalog;

    /**
     * @param author who wrote the title and the description
     * @param merge null for an issue
     */
    record Snapshot(
            GitLabWorkRepository.Origin origin,
            WorkFacts current,
            PersonIdentity author,
            Proof proof,
            String grant,
            @Nullable Merge merge) {}

    /**
     * @param checks the jobs of the pipeline that ran for the head, or null when none were read
     * @param changeAuthors the people of the commits in a stable order, or null when this purpose may not read the change
     */
    record Merge(
            ChangeDiscussion.Said said,
            @Nullable HeadCheckRuns checks,
            @Nullable List<PersonIdentity> changeAuthors) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Optional<Snapshot> read(Access access, ItemRef item, String revision) {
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
        Merge merge = null;
        var accounts = new TreeSet<Long>(List.of(author.id()));
        var dependencies = new LinkedHashSet<String>();
        dependencies.add(SourceDependencies.writer(identity));
        if (!issue) {
            var pull = pulls.findById(source).orElse(null);
            if (pull == null) return Optional.empty();
            var provider = new IdentityProviderLookup.Provider(
                    origin.providerId(), IdentityProviderType.GITLAB, active.origin());
            // GitLab can show a merge request to a person who may not read the code. Its checks run on that code.
            boolean code = readers.proof(
                            workspace,
                            connection,
                            origin.repositoryId(),
                            access.accountId(),
                            Set.of(Feature.CHANGES, Feature.FILES))
                    .isPresent();
            merge = merge(item, revision, pull, provider, purpose, code);
            var writers = new LinkedHashSet<>(merge.said().writers());
            if (merge.changeAuthors() != null) writers.addAll(merge.changeAuthors());
            for (var writer : writers) {
                dependencies.add(SourceDependencies.writer(writer));
                identities.accountFor(writer).ifPresent(accounts::add);
            }
            for (var id : merge.said().related()) dependencies.add(SourceDependencies.item(workspace, id));
            for (var comment : merge.said().inline())
                dependencies.add(CommentErasure.key(workspace, item.itemId(), comment.nativeId()));
            for (var comment : merge.said().general())
                dependencies.add(CommentErasure.generalKey(workspace, item.itemId(), comment.nativeId()));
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
                        Long.toString(active.version()),
                        merge == null ? null : Boolean.toString(merge.changeAuthors() != null),
                        purpose.name())
                .value();
        dependencies.add(place);
        var content = new CanonicalDigest();
        dependencies.forEach(content::add);
        if (merge != null) content.add(ScmVersion.contentHash(mapper.writeValueAsBytes(merge)));
        return Optional.of(new Snapshot(
                origin,
                current,
                identity,
                new Proof(grant.expiresAt(), List.copyOf(dependencies), List.copyOf(accounts), content.hex()),
                grant.dependency(),
                merge));
    }

    private Merge merge(
            ItemRef item,
            String revision,
            PullRequest pull,
            IdentityProviderLookup.Provider provider,
            SourceUsePurpose purpose,
            boolean code) {
        boolean review = purpose == SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW;
        return new Merge(
                discussions.read(item, pull, provider, IntegrationKind.GITLAB, purpose),
                code && catalog.isSourceUsePermitted(PullRequestContentSource.CHECKS, purpose)
                        ? checks(pull, provider.serverUrl())
                        : null,
                review
                                && code
                                && catalog.isSourceUsePermitted(PullRequestContentSource.DIFF, purpose)
                                && permissions
                                        .partlyWithheld(List.of(item), SourceReadAudience.PROCESSING)
                                        .isEmpty()
                        ? changeAuthors(item, revision)
                        : null);
    }

    private @Nullable List<PersonIdentity> changeAuthors(ItemRef item, String revision) {
        try {
            return items.changeAuthors(items.pin(item, new ItemVersion(revision, null)))
                    .map(authors -> authors.stream()
                            .sorted(Comparator.comparing(PersonIdentity::subject))
                            .toList())
                    .orElse(null);
        } catch (ItemCaptureException unavailable) {
            return null;
        }
    }

    /** GitLab can still show the pipeline of an earlier commit as the head pipeline. That one says nothing here. */
    static @Nullable HeadCheckRuns checks(PullRequest pull, String origin) {
        var head = pull.getHeadRefOid();
        var observed = pull.getHeadCheckObservedAt();
        if (head == null || observed == null) return null;
        var pipeline = pull.getHeadPipelineDetails();
        if (pipeline == null || !head.equals(pipeline.sha()))
            return head.equals(pull.getHeadCheckSha()) && pull.getHeadCheckState() == CheckState.NO_PIPELINE
                    ? new HeadCheckRuns(head, List.of(), true, observed, null)
                    : null;
        var runs = pipeline.jobs().stream()
                .map(job -> new HeadCheckRuns.Run(
                        job.name(),
                        job.stage(),
                        job.status().toLowerCase(Locale.ROOT),
                        ENDED.contains(job.status()),
                        job.path() == null ? null : origin + job.path(),
                        job.startedAt(),
                        job.finishedAt()))
                .toList();
        return new HeadCheckRuns(
                head, runs, pipeline.complete() && runs.stream().allMatch(HeadCheckRuns.Run::finished), observed, null);
    }

    boolean readsRepository() {
        return catalog.isSourceUsePermitted(
                RepositoryTreeContentSource.KIND, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW);
    }
}
