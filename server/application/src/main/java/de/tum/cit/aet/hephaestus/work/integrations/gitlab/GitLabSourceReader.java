package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Access;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Entry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Files;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Section;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Tree;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeSections;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.IssueContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.RepositoryTreeContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmSavedFiles;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWork;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.SourceOperationManifest;
import de.tum.cit.aet.hephaestus.work.spi.SourceOperationManifest.Proof;
import de.tum.cit.aet.hephaestus.work.spi.SourceOperationManifest.Standing;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@RequiredArgsConstructor
class GitLabSourceReader implements SourceOperationManifest.Reader {
    private final GitLabActivity activity;
    private final ScmItemService items;
    private final ScmSavedFiles savedFiles;
    private final ChangeSections change;
    private final GitLabClosingIssues closing;
    private final GitLabClosingInventory inventory;
    private final ObjectMapper mapper;

    @Override
    public Optional<Proof> authorize(Access access, ItemRef item, String revision) {
        return activity.read(access, item, revision).map(GitLabActivity.Snapshot::proof);
    }

    @Override
    public Optional<Standing> standing(Access access, ItemRef item) {
        return activity.standing(access, item);
    }

    @Override
    public boolean prepare(Access access, ItemSnapshot pinned) {
        boolean linked = closing.fetchMissing(pinned);
        return items.fetchMissing(pinned) || linked;
    }

    @Override
    public Optional<Files> files(Access access, ItemRef item, String revision, Tree tree) {
        if (access.ownerKind().equals("mentor") || !tree.kind().equals(RepositoryTreeContentSource.KIND))
            return Optional.empty();
        if (ScmVersion.headNamedBy(revision).filter(tree.revision()::equals).isEmpty()) return Optional.empty();
        return Optional.of(
                access.ownerKind().equals("calibration")
                        ? savedFiles.at(item, tree.revision())
                        : items.reviewedFiles(items.pin(item, new ItemVersion(revision, null))));
    }

    @Override
    public List<Section> read(Access access, ItemSnapshot pinned) {
        var item = pinned.item();
        var revision = pinned.version().value();
        var admitted = activity.read(access, item, revision).orElse(null);
        if (admitted == null) return List.of();
        var current = admitted.current();
        var origin = admitted.origin();
        boolean merge = item.kind().equals(ScmItemEvents.MERGE_REQUEST);
        var kind = merge ? PullRequestContentSource.CORE : IssueContentSource.CORE;
        String key = ScmVersion.ofContentDigest("gitlab", item.toString(), origin.toString())
                .value();
        var record = mapper.createObjectNode();
        record.put("title", current.title());
        record.put("body", current.body());
        record.put("repository", origin.repository());
        record.put("repositoryId", origin.projectId());
        record.put("number", origin.iid());
        record.put("nativeId", origin.nativeId());
        var life = admitted.life();
        record.put("state", life.state().name());
        if (life.openedAt() != null) record.put("openedAt", life.openedAt().toString());
        if (life.closedAt() != null) record.put("closedAt", life.closedAt().toString());
        var issue = admitted.issue();
        if (issue != null) issue.describe(record);
        if (merge) {
            var parsed = ScmVersion.parse(pinned.version()).orElse(null);
            if (parsed == null
                    || !parsed.head().equals(current.head())
                    || !parsed.base().equals(current.base())) return List.of();
            record.put("headBranch", current.sourceBranch());
            record.put("base", parsed.base());
            record.put("commit_sha", parsed.head());
            if (life.draft() != null) record.put("is_draft", life.draft());
            if (life.state() == StoredWork.State.MERGED) {
                if (life.mergedAt() != null)
                    record.put("mergedAt", life.mergedAt().toString());
                ChangeSections.mergedByAuthor(record, life.mergedByAuthor());
            }
        }
        List<Entry> entries = new ArrayList<>();
        var writers = List.of(admitted.author());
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
                writers));
        String body = current.body();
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
                    writers));
        var result = new ArrayList<Section>();
        result.add(new Section("record", "complete", entries, List.of()));
        var place = new ChangeSections.Place(key, admitted.grant(), pinned.version());
        if (issue != null && issue.said() != null)
            result.add(change.discussion(place, IssueContentSource.COMMENTS, issue.said()));
        var merged = admitted.merge();
        String head = current.head();
        if (merged == null || head == null) return result;
        result.add(change.decisions(place, merged.said()));
        result.add(change.checks(place, merged.checks(), head, "GitLab"));
        result.add(change.discussion(place, merged.said()));
        boolean mentor = access.ownerKind().equals("mentor");
        var linked = merged.issues();
        if (linked != null) {
            boolean confirmed =
                    !mentor && linked.listUnread() && inventory.confirms(item.workspaceId(), admitted, linked);
            result.add(change.issues(place, confirmed ? linked.withClosingConfirmed() : linked));
        }
        if (mentor) return result;
        var authors = merged.changeAuthors();
        result.addAll(
                authors == null
                        ? ChangeSections.unavailable(head)
                        : change.change(place, pinned, activity.readsRepository(), authors));
        return result;
    }
}
