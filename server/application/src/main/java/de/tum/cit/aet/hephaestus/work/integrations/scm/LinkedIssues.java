package de.tum.cit.aet.hephaestus.work.integrations.scm;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.IssueMentions;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmCaptureConsent;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Gatherers;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** The issues that a pull request closes or names, as one purpose may read them, and what is not known of them. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class LinkedIssues {
    private static final int NUMBERS_PER_QUERY = 1000;
    private static final String CLOSES = "closesOnMerge";

    private final IssueRepository issues;
    private final ChangeDiscussion discussions;
    private final ScmItemService items;
    private final ScmCaptureConsent consent;

    /**
     * The order of each list is the same in every server, because a reader hashes this record.
     *
     * @param references each place in the record that names an issue, by the field of the record
     * @param unresolved the numbers that the change names and this record has no item for
     * @param related the items that a copy of this record depends on
     */
    public record Linked(
            List<Item> items,
            List<IssueMentions.Occurrence> references,
            List<Integer> unresolved,
            List<IssueMentions.Elsewhere> otherRepositories,
            List<Text> texts,
            List<String> gaps,
            List<Long> related) {
        public Linked {
            items = List.copyOf(items);
            references = List.copyOf(references);
            unresolved = List.copyOf(unresolved);
            otherRepositories = List.copyOf(otherRepositories);
            texts = List.copyOf(texts);
            gaps = List.copyOf(gaps);
            related = List.copyOf(related);
        }

        /** Whether the words of the change were all read, and the change closes and names no issue. */
        public boolean namesNothing() {
            // The first gap is the list of the provider, which no copy proves whole.
            return gaps.size() == 1
                    && items.isEmpty()
                    && references.isEmpty()
                    && unresolved.isEmpty()
                    && otherRepositories.isEmpty();
        }

        /** The numbers of the issues that this record says the change closes. */
        public Set<Integer> closing() {
            return items.stream()
                    .filter(item -> item.how().equals(CLOSES))
                    .map(Item::number)
                    .collect(Collectors.toUnmodifiableSet());
        }

        /** This record after the provider itself confirmed {@link #closing()} for the same change. */
        public Linked withClosingConfirmed() {
            return new Linked(
                    items, references, unresolved, otherRepositories, texts, gaps.subList(1, gaps.size()), related);
        }

        public List<PersonIdentity> writers() {
            return texts.stream()
                    .map(Text::writer)
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();
        }
    }

    /**
     * @param how whether the provider closes the issue with this change, or the words of the change only name it
     * @param change whether the number is another pull request
     * @param leftOut whether only the number may be read
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Item(
            int number,
            boolean local,
            String how,
            boolean change,
            boolean leftOut,
            @Nullable String title,
            Issue.@Nullable State state,
            @Nullable Instant createdAt,
            @Nullable Instant closedAt,
            @Nullable String url,
            @Nullable List<String> labels) {
        private static Item numberOnly(int number, String how, boolean change) {
            return new Item(number, true, how, change, true, null, null, null, null, null, null);
        }
    }

    /** @param writer null if the provider no longer names the author */
    public record Text(
            int number, String text, @JsonIgnore @Nullable PersonIdentity writer) {}

    /**
     * The caller has admitted {@code pinned} and its connection for this purpose.
     *
     * @param issuesReadable whether the reader may read the issues of the repository
     * @param codeReadable whether the reader may read the commits of the change
     */
    public Linked read(
            ItemSnapshot pinned,
            PullRequest pull,
            IdentityProviderLookup.Provider provider,
            SourceUsePurpose purpose,
            boolean issuesReadable,
            boolean codeReadable) {
        var item = pinned.item();
        String name = provider.type().displayName();
        List<String> gaps = new ArrayList<>();
        gaps.add("Issues that " + name + " links to this change and that Hephaestus has not read");
        var mentions = items.issueMentions(pinned, codeReadable)
                .or(() -> items.issueMentions(pinned, false))
                .orElse(null);
        if (mentions == null) {
            gaps.add("Issues that the words of this change name");
            mentions = new IssueMentions(Set.of(), List.of(), List.of(), true);
        }
        if (!mentions.commits()) gaps.add("Issues that only the commit messages name");
        if (!issuesReadable) gaps.add("The issues of this repository, which this reader may not read on " + name);

        boolean together = provider.type().numbersIssuesAndChangesTogether();
        var found = new TreeMap<Integer, Issue>();
        var closing = new LinkedHashSet<Integer>();
        if (issuesReadable) {
            for (var issue : pull.getClosingIssues()) {
                if (!Objects.equals(pull.requireRepository(), issue.getRepository()) || issue.getDeletedAt() != null)
                    continue;
                closing.add(issue.getNumber());
                found.put(issue.getNumber(), issue);
            }
            long repository = pull.requireRepository().getId();
            mentions.numbers().stream()
                    .filter(number -> !closing.contains(number))
                    .gather(Gatherers.windowFixed(NUMBERS_PER_QUERY))
                    .flatMap(numbers -> issues.findAllByRepositoryIdAndNumberIn(repository, numbers, together).stream())
                    .forEach(issue -> found.put(issue.getNumber(), issue));
        }

        List<Item> linked = new ArrayList<>();
        List<Text> texts = new ArrayList<>();
        Set<Long> related = new LinkedHashSet<>();
        int leftOut = 0;
        long repositoryItem = Objects.requireNonNull(item.parentId());
        var ids = found.values().stream().map(Issue::getId).toList();
        var admitted = discussions.admitted(item, ScmItemEvents.ISSUE, repositoryItem, ids, purpose);
        Map<Long, ItemRef> changes = together
                ? discussions.admitted(
                        item,
                        ScmItemEvents.PULL_REQUEST,
                        repositoryItem,
                        ids.stream().filter(id -> !admitted.containsKey(id)).toList(),
                        purpose)
                : Map.of();
        // An issue that this purpose may not read looks the same as one that nobody stored: its number stays
        // unresolved.
        var unresolved = new TreeSet<>(mentions.numbers());
        for (var issue : found.values()) {
            int number = issue.getNumber();
            var target = admitted.get(issue.getId());
            var ref = target != null ? target : changes.get(issue.getId());
            if (ref == null) continue;
            unresolved.remove(number);
            related.add(repositoryItem);
            related.add(ref.itemId());
            String how = closing.contains(number) ? CLOSES : "mentions";
            if (target == null) {
                linked.add(Item.numberOnly(number, how, true));
                continue;
            }
            var author = issue.getAuthor();
            if (issue.isAuthoredTextErased() || (author != null && !consent.mayRead(author, provider))) {
                leftOut++;
                linked.add(Item.numberOnly(number, how, false));
                continue;
            }
            linked.add(new Item(
                    number,
                    true,
                    how,
                    false,
                    false,
                    issue.getTitle(),
                    issue.getState(),
                    issue.getCreatedAt(),
                    issue.getClosedAt(),
                    issue.getHtmlUrl(),
                    issue.getLabels().stream().map(Label::getName).sorted().toList()));
            texts.add(new Text(
                    number,
                    "# " + issue.getTitle() + "\n\n" + Objects.requireNonNullElse(issue.getBody(), ""),
                    author == null
                            ? null
                            : new PersonIdentity(provider.id(), Long.toString(author.getNativeId()), null)));
        }
        if (issuesReadable && !unresolved.isEmpty())
            gaps.add(ChangeDiscussion.plural(unresolved.size(), "issue")
                    + " that this change names and that Hephaestus has not read");
        if (leftOut > 0) gaps.add(ChangeDiscussion.withheld(leftOut, "issue"));
        return new Linked(
                linked,
                mentions.occurrences().stream().map(LinkedIssues::inRecord).toList(),
                List.copyOf(unresolved),
                mentions.elsewhere(),
                texts,
                gaps,
                List.copyOf(related));
    }

    /** The record of a change has the branch name under the name that the providers use. */
    private static IssueMentions.Occurrence inRecord(IssueMentions.Occurrence place) {
        return place.field().equals("source_branch")
                ? new IssueMentions.Occurrence("headBranch", place.start(), place.end(), place.number(), place.local())
                : place;
    }
}
