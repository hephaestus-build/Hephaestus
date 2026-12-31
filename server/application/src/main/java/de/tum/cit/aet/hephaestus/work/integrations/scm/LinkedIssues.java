package de.tum.cit.aet.hephaestus.work.integrations.scm;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.IssueMentions;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmCaptureConsent;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredChange;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredIssue;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWork;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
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

    private final StoredWorkReader stored;
    private final ChangeDiscussion discussions;
    private final ScmItemService items;
    private final ScmCaptureConsent consent;

    /**
     * The order of each list is the same in every server, because a reader hashes this record.
     *
     * @param references each place in the record that names an issue, by the field of the record
     * @param unresolved the numbers that the change names and this record has no item for
     * @param related the items that a copy of this record depends on
     * @param listUnread whether the reader may read issues, but nobody read which issues the provider links. Then the
     *     first gap says so.
     */
    public record Linked(
            List<Item> items,
            List<IssueMentions.Occurrence> references,
            List<Integer> unresolved,
            List<IssueMentions.Elsewhere> otherRepositories,
            List<Text> texts,
            List<String> gaps,
            List<Long> related,
            @JsonIgnore boolean listUnread) {
        public Linked {
            items = List.copyOf(items);
            references = List.copyOf(references);
            unresolved = List.copyOf(unresolved);
            otherRepositories = List.copyOf(otherRepositories);
            texts = List.copyOf(texts);
            gaps = List.copyOf(gaps);
            related = List.copyOf(related);
        }

        /** The issues of the repository that this record says the change closes. */
        public Set<Integer> closing() {
            return items.stream()
                    .filter(item -> item.how().equals(CLOSES))
                    .map(Item::number)
                    .collect(Collectors.toUnmodifiableSet());
        }

        /** This record after the provider itself listed exactly the issues of {@link #closing}. Other gaps stay. */
        public Linked withClosingConfirmed() {
            if (!listUnread) return this;
            return new Linked(
                    items,
                    references,
                    unresolved,
                    otherRepositories,
                    texts,
                    gaps.subList(1, gaps.size()),
                    related,
                    false);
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
            StoredWork.@Nullable State state,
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
            StoredChange closer,
            IdentityProviderLookup.Provider provider,
            SourceUsePurpose purpose,
            boolean issuesReadable,
            boolean codeReadable) {
        var item = pinned.item();
        String name = provider.type().displayName();
        List<String> gaps = new ArrayList<>();
        Integer listed = issuesReadable ? closer.closingIssues() : null;
        String unread = "that " + name + " links to this change and that Hephaestus has not read";
        if (listed == null) gaps.add("Issues " + unread);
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
        // By number, whether it names an issue or another change.
        var found = new TreeMap<Integer, Long>();
        var issues = new HashMap<Integer, StoredIssue>();
        var closing = new LinkedHashSet<Integer>();
        if (issuesReadable) {
            long repository = closer.work().repository().id();
            for (var issue : stored.closedBy(closer.work().id())) {
                if (issue.work().repository().id() != repository || !readable(issue.work())) continue;
                closing.add(issue.work().number());
                issues.put(issue.work().number(), issue);
            }
            mentions.numbers().stream()
                    .filter(number -> !closing.contains(number))
                    .gather(Gatherers.windowFixed(NUMBERS_PER_QUERY))
                    .forEach(numbers -> {
                        for (var issue : stored.issues(repository, numbers))
                            if (readable(issue.work())) issues.put(issue.work().number(), issue);
                        if (together) found.putAll(stored.changesNumbered(repository, numbers));
                    });
            issues.forEach((number, issue) -> found.put(number, issue.work().id()));
        }

        List<Item> linked = new ArrayList<>();
        List<Text> texts = new ArrayList<>();
        Set<Long> related = new LinkedHashSet<>();
        int leftOut = 0;
        long repositoryItem = Objects.requireNonNull(item.parentId());
        var ids = issues.values().stream().map(issue -> issue.work().id()).toList();
        var admitted = discussions.admitted(item, ScmItemEvents.ISSUE, repositoryItem, ids, purpose);
        var changes = discussions.admitted(
                item,
                ScmItemEvents.PULL_REQUEST,
                repositoryItem,
                found.values().stream().filter(id -> !ids.contains(id)).toList(),
                purpose);
        // An issue that this purpose may not read looks the same as one that nobody stored: its number stays
        // unresolved.
        var unresolved = new TreeSet<>(mentions.numbers());
        for (var entry : found.entrySet()) {
            int number = entry.getKey();
            var issue = issues.get(number);
            var target = issue == null ? null : admitted.get(entry.getValue());
            var ref = target != null ? target : changes.get(entry.getValue());
            if (ref == null) continue;
            unresolved.remove(number);
            related.add(repositoryItem);
            related.add(ref.itemId());
            String how = closing.contains(number) ? CLOSES : "mentions";
            if (issue == null) {
                linked.add(Item.numberOnly(number, how, true));
                continue;
            }
            var work = issue.work();
            var author = work.author();
            if (work.authoredTextErased() || (author != null && !consent.mayRead(author, provider))) {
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
                    work.title(),
                    work.state(),
                    work.createdAt(),
                    work.closedAt(),
                    work.url(),
                    work.labels().stream().sorted().toList()));
            texts.add(new Text(
                    number,
                    "# " + work.title() + "\n\n" + Objects.requireNonNullElse(work.body(), ""),
                    author == null
                            ? null
                            : new PersonIdentity(provider.id(), Long.toString(author.getNativeId()), null)));
        }
        // One number for each reason: an issue that this reader may not know of must look like one that nobody stored.
        long closes = linked.stream().filter(row -> row.how().equals(CLOSES)).count();
        if (listed != null && listed > closes)
            gaps.add(ChangeDiscussion.plural(Math.toIntExact(listed - closes), "issue") + " " + unread);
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
                List.copyOf(related),
                issuesReadable && listed == null);
    }

    /** An issue without a title was only named by other work, and nobody has read it yet. */
    private static boolean readable(StoredWork issue) {
        return issue.deletedAt() == null && issue.title() != null;
    }

    /** The record of a change has the branch name under the name that the providers use. */
    private static IssueMentions.Occurrence inRecord(IssueMentions.Occurrence place) {
        return place.field().equals("source_branch")
                ? new IssueMentions.Occurrence("headBranch", place.start(), place.end(), place.number(), place.local())
                : place;
    }
}
