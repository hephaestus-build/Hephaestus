package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** The tables that GitHub and GitLab still share. It goes when both tools read their own. */
public abstract class StoredWorkRows implements ToolWorkRows, ToolWorkHistory {
    private final IntegrationKind tool;
    private final boolean keepsReviewersListed;
    private final StoredWorkRowsRepository rows;

    protected StoredWorkRows(ScmManifest manifest, StoredWorkRowsRepository rows) {
        tool = manifest.kind();
        keepsReviewersListed = manifest.keepsReviewersListed();
        this.rows = rows;
    }

    @Override
    public IntegrationKind tool() {
        return tool;
    }

    @Override
    public Optional<Work> work(ItemKind kind, long sourceId) {
        return rows.work(type(kind), sourceId);
    }

    @Override
    public List<Involved> people(ItemKind kind, long sourceId) {
        return rows.people(type(kind), sourceId).stream()
                .map(row -> new Involved(
                        Role.valueOf(row.role()),
                        new Account(row.id(), row.login(), row.name(), row.avatar(), row.url())))
                .toList();
    }

    @Override
    public Map<Long, List<Label>> labels(ItemKind kind, Collection<Long> sourceIds) {
        if (sourceIds.isEmpty()) return Map.of();
        return rows.labels(type(kind), sourceIds).stream()
                .collect(Collectors.groupingBy(
                        StoredWorkRowsRepository.LabelRow::sourceId,
                        Collectors.mapping(row -> new Label(row.id(), row.name(), row.color()), Collectors.toList())));
    }

    @Override
    public Map<Long, List<Reviewer>> reviewers(Collection<Long> sourceIds) {
        if (sourceIds.isEmpty()) return Map.of();
        return rows.reviewers(sourceIds, keepsReviewersListed).stream()
                .collect(Collectors.groupingBy(
                        StoredWorkRowsRepository.ReviewerRow::sourceId,
                        Collectors.mapping(
                                row -> new Reviewer(
                                        new Account(row.id(), row.login(), row.name(), row.avatar(), row.url()),
                                        Standing.valueOf(row.standing()),
                                        row.requestedAt(),
                                        account(row.byId(), row.byLogin(), row.byName(), row.byAvatar(), row.byUrl())),
                                Collectors.toList())));
    }

    @Override
    public List<TeamRequest> requestedTeams(long sourceId, Collection<Long> organizations) {
        if (organizations.isEmpty()) return List.of();
        return rows.requestedTeams(sourceId, organizations).stream()
                .map(row -> new TeamRequest(
                        row.id(),
                        row.name(),
                        row.slug(),
                        row.at(),
                        account(row.byId(), row.byLogin(), row.byName(), row.byAvatar(), row.byUrl())))
                .toList();
    }

    @Override
    public List<CommitAuthor> commitAuthors(long sourceId, Collection<String> shas) {
        if (shas.isEmpty()) return List.of();
        return rows.commitAuthors(sourceId, shas).stream()
                .map(row -> new CommitAuthor(
                        row.sha(), row.erased(), account(row.id(), row.login(), row.name(), row.avatar(), row.url())))
                .toList();
    }

    @Override
    public ToolWorkHistory happened() {
        return this;
    }

    @Override
    public List<Event> history(ItemKind kind, long sourceId, int maximum) {
        return rows.history(type(kind), sourceId, maximum).stream()
                .map(row -> new Event(
                        row.id(),
                        row.kind(),
                        row.at(),
                        account(row.actorId(), row.login(), row.name(), row.avatar(), row.profile()),
                        row.body(),
                        row.path(),
                        row.line(),
                        row.threadId(),
                        row.decision(),
                        row.url()))
                .toList();
    }

    @Override
    public List<Reply> replies(long sourceId, int maximum) {
        return rows.replies(sourceId, maximum).stream()
                .map(row -> new Reply(
                        row.threadId(),
                        row.resolved(),
                        row.outdated(),
                        row.id(),
                        row.at(),
                        row.body(),
                        row.url(),
                        new Account(row.authorId(), row.login(), row.name(), row.avatar(), row.profile()),
                        row.root(),
                        row.path(),
                        row.side(),
                        row.startSide(),
                        row.sha(),
                        row.line(),
                        row.startLine(),
                        row.originalSha(),
                        row.originalLine(),
                        row.originalStartLine()))
                .toList();
    }

    private static String type(ItemKind kind) {
        return kind.equals(ScmItemEvents.PULL_REQUEST) ? "PULL_REQUEST" : "ISSUE";
    }

    private static @Nullable Account account(
            @Nullable Long id,
            @Nullable String login,
            @Nullable String name,
            @Nullable String avatar,
            @Nullable String url) {
        return id == null || login == null ? null : new Account(id, login, name, avatar, url);
    }
}
