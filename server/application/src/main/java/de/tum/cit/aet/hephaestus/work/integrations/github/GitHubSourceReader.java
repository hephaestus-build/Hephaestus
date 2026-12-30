package de.tum.cit.aet.hephaestus.work.integrations.github;

import de.tum.cit.aet.hephaestus.accounts.people.People;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeDiscussion;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeSections;
import de.tum.cit.aet.hephaestus.work.integrations.scm.CommentErasure;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.IssueContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.LinkedWorkItemContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.RepositoryTreeContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.SourceOperationManifest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitHubSourceReader implements SourceOperationManifest.Reader {
    private final GitHubActivity activity;
    private final PersonIdentityResolver identities;
    private final People people;
    private final ObjectMapper mapper;
    private final ScmItemService items;
    private final GitHubClosingInventory inventory;
    private final ChangeSections change;

    @Override
    public Optional<SourceOperationManifest.Proof> authorize(
            SourceOperations.Access access, ItemRef item, String revision) {
        if (revision.isBlank() || revision.length() > 1024) return Optional.empty();
        var current = load(access, item, new ItemVersion(revision, null)).orElse(null);
        if (current == null) return Optional.empty();
        var accounts = new TreeSet<Long>();
        var dependencies = new TreeSet<String>();
        dependencies.add(current.connectionEpoch());
        dependencies.add(ScmVersion.contentHash(mapper.writeValueAsBytes(current.origin())));
        for (var id : current.relatedItems()) dependencies.add(SourceDependencies.item(item.workspaceId(), id));
        if (current.detail() instanceof GitHubActivity.Pull pull) {
            for (var comment : pull.said().inline()) {
                dependencies.add(CommentErasure.key(item.workspaceId(), item.itemId(), comment.nativeId()));
                if (comment.replyToFeedback() != null)
                    dependencies.add(CommentErasure.key(item.workspaceId(), item.itemId(), comment.replyToFeedback()));
            }
            for (var comment : pull.said().general())
                dependencies.add(CommentErasure.generalKey(item.workspaceId(), item.itemId(), comment.nativeId()));
        }
        for (var writer : current.contributors()) {
            var account = identities.accountFor(writer);
            account.ifPresent(accounts::add);
            dependencies.add(SourceDependencies.writer(writer));
            dependencies.add(ScmVersion.ofContentDigest(
                            Long.toString(writer.providerId()),
                            writer.subject(),
                            account.map(Object::toString).orElse(null))
                    .value());
        }
        var contributors = Set.copyOf(accounts);
        accounts.add(access.accountId());
        var views = people.findAll(accounts);
        String viewer = null;
        for (var id : accounts) {
            var view = views.get(id);
            if (view == null || view.erased()) return Optional.empty();
            String choice = ScmVersion.ofContentDigest(
                            id.toString(), String.valueOf(view.aiChoice()), String.valueOf(view.aiChoiceAt()))
                    .value();
            if (contributors.contains(id)) dependencies.add(choice);
            else viewer = choice;
        }
        // The keys say who may read. The content says what another reader must see to share a result.
        var content = new CanonicalDigest().add(ScmVersion.contentHash(mapper.writeValueAsBytes(current.detail())));
        dependencies.forEach(content::add);
        if (viewer != null) dependencies.add(viewer);
        return Optional.of(new SourceOperationManifest.Proof(
                current.grant().expiresAt(), List.copyOf(dependencies), List.copyOf(accounts), content.hex()));
    }

    private Optional<GitHubActivity.Snapshot> load(SourceOperations.Access access, ItemRef item, ItemVersion version) {
        if (!(access.ownerKind().equals("calibration")
                        ? access.audience().equals("OPERATIONAL")
                        : access.audience().equals("PERSONAL"))
                || access.workspaceId() != item.workspaceId()
                || access.accountId() <= 0) return Optional.empty();
        var purpose = switch (access.ownerKind()) {
            case "mentor" -> SourceUsePurpose.CONVERSATIONAL_MENTORING;
            case "review", "run", "calibration" -> SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW;
            default -> throw new IllegalArgumentException("Unknown source owner");
        };
        return activity.read(item, version, access.accountId(), purpose);
    }

    @Override
    public boolean prepare(SourceOperations.Access access, ItemSnapshot pinned) {
        return items.fetchMissing(pinned);
    }

    @Override
    public List<SourceOperations.Section> read(SourceOperations.Access access, ItemSnapshot pinned) {
        var current = load(access, pinned.item(), pinned.version()).orElse(null);
        if (current == null || !current.version().equals(pinned.version())) return List.of();
        var facts = sections(current);
        if (!(current.detail() instanceof GitHubActivity.Pull pull)
                || access.ownerKind().equals("mentor")) return facts;
        var result = new ArrayList<>(facts);
        var check = current.closingCheck();
        if (check != null && inventory.empty(current.origin(), pull, check)) {
            result.add(new SourceOperations.Section("issues", "complete", List.of(), List.of()));
        }
        var authors = current.changeAuthors();
        if (authors != null) {
            result.addAll(change.change(place(current), pinned, activity.readsRepository(), authors));
        } else {
            result.addAll(ChangeSections.unavailable(pull.head()));
        }
        return List.copyOf(result);
    }

    @Override
    public Optional<SourceOperations.Files> files(
            SourceOperations.Access access, ItemRef item, String revision, SourceOperations.Tree tree) {
        if (access.ownerKind().equals("mentor") || !tree.kind().equals(RepositoryTreeContentSource.KIND))
            return Optional.empty();
        var pinned = items.pin(item, new ItemVersion(revision, null));
        if (!ScmVersion.reviewedHead(pinned.version()).equals(tree.revision())) return Optional.empty();
        return Optional.of(items.reviewedFiles(pinned));
    }

    List<SourceOperations.Section> sections(GitHubActivity.Snapshot current) {
        List<SourceOperations.Section> result = new ArrayList<>();
        switch (current.detail()) {
            case GitHubActivity.Submitted review -> result.add(decision(current, review.decision()));
            case GitHubActivity.Ticket issue -> result.add(record(current, issue, null));
            case GitHubActivity.Pull pull -> {
                result.add(record(current, pull.ticket(), pull));
                result.add(change.decisions(place(current), pull.said()));
                result.add(change.checks(place(current), pull.checks(), pull.head(), "GitHub"));
                result.add(change.discussion(place(current), pull.said()));
                if (!pull.closing().isEmpty()) {
                    var issues = pull.closing().stream()
                            .map(link -> Map.of("number", link.number(), "revision", link.revision()))
                            .toList();
                    result.add(partial(
                            "issues",
                            List.of(entry(
                                    current,
                                    LinkedWorkItemContentSource.KIND,
                                    "item/issues.json",
                                    mapper.writeValueAsString(Map.of("items", issues)),
                                    List.of()))));
                }
            }
        }
        return List.copyOf(result);
    }

    private SourceOperations.Section record(
            GitHubActivity.Snapshot current, GitHubActivity.Ticket ticket, GitHubActivity.@Nullable Pull pull) {
        var kind = pull == null ? IssueContentSource.CORE : PullRequestContentSource.CORE;
        ObjectNode record = mapper.valueToTree(ticket);
        record.put("repository", current.origin().repository());
        record.put("repositoryId", current.origin().repositoryId());
        if (pull != null) {
            record.put("base", pull.base());
            record.put("commit_sha", pull.head());
            record.put("baseBranch", pull.baseBranch());
            record.put("headBranch", pull.headBranch());
            record.put("is_draft", pull.draft());
            if (pull.mergedAt() != null) record.put("mergedAt", pull.mergedAt().toString());
            if (pull.mergeCommit() != null) record.put("mergeCommit", pull.mergeCommit());
            if (pull.reviewDecision() != null)
                record.put("review_decision", pull.reviewDecision().name());
        }
        List<SourceOperations.Entry> entries = new ArrayList<>();
        entries.add(entry(current, kind, "item/record.json", mapper.writeValueAsString(record), current.authors()));
        if (ticket.body() != null && !ticket.body().isBlank())
            entries.add(entry(current, kind, "item/description.md", ticket.body(), current.authors()));
        return new SourceOperations.Section("record", "complete", entries, List.of());
    }

    private SourceOperations.Section decision(GitHubActivity.Snapshot current, ChangeDiscussion.Decision decision) {
        return partial("decisions", List.of(change.decisions(place(current), List.of(decision))));
    }

    private static SourceOperations.Section partial(String scope, List<SourceOperations.Entry> entries) {
        return new SourceOperations.Section(scope, "partial", entries, List.of("INCOMPLETE"));
    }

    private static ChangeSections.Place place(GitHubActivity.Snapshot current) {
        return new ChangeSections.Place(
                current.connectionEpoch(), current.grant().dependency(), current.version());
    }

    private static SourceOperations.Entry entry(
            GitHubActivity.Snapshot current, SourceKind kind, String path, String text, List<PersonIdentity> writers) {
        return place(current).entry(kind, path, text, null, writers);
    }
}
