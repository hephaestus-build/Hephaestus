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
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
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

    private final ChangeDiscussion discussions;
    private final ScmItemService items;
    private final ScmCaptureConsent consent;

    /** What a tool stores of the work that one change can name, in the repository of the change. */
    public interface Stored {
        /** The issues that the tool closes with the change. */
        List<NamedIssue> closing();

        /** The issues with these numbers and, where both share one sequence, the changes. */
        List<Named> numbered(Collection<Integer> numbers);
    }

    public sealed interface Named {
        /** The source id of its item. */
        long id();

        int number();
    }

    public record NamedChange(long id, int number) implements Named {}

    /** @param erased whether an erasure removed the text */
    public record NamedIssue(
            long id,
            int number,
            @Nullable User author,
            boolean erased,
            String title,
            @Nullable String body,
            State state,
            @Nullable Instant createdAt,
            @Nullable Instant closedAt,
            @Nullable String url,
            List<String> labels)
            implements Named {}

    public enum State {
        OPEN,
        CLOSED,
    }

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
            @Nullable State state,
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
            Stored stored,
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

        var found = new TreeMap<Integer, Named>();
        var closing = new LinkedHashSet<Integer>();
        if (issuesReadable) {
            for (var issue : stored.closing()) {
                closing.add(issue.number());
                found.put(issue.number(), issue);
            }
            mentions.numbers().stream()
                    .filter(number -> !closing.contains(number))
                    .gather(Gatherers.windowFixed(NUMBERS_PER_QUERY))
                    .flatMap(numbers -> stored.numbered(numbers).stream())
                    .forEach(named -> found.put(named.number(), named));
        }

        List<Item> linked = new ArrayList<>();
        List<Text> texts = new ArrayList<>();
        Set<Long> related = new LinkedHashSet<>();
        int leftOut = 0;
        long repositoryItem = Objects.requireNonNull(item.parentId());
        var issueIds = new ArrayList<Long>();
        var changeIds = new ArrayList<Long>();
        for (var named : found.values()) (named instanceof NamedIssue ? issueIds : changeIds).add(named.id());
        var issues = discussions.admitted(item, ScmItemEvents.ISSUE, repositoryItem, issueIds, purpose);
        var changes = discussions.admitted(item, ScmItemEvents.PULL_REQUEST, repositoryItem, changeIds, purpose);
        // An issue that this purpose may not read looks the same as one that nobody stored: its number stays
        // unresolved.
        var unresolved = new TreeSet<>(mentions.numbers());
        for (var named : found.values()) {
            int number = named.number();
            var ref = (named instanceof NamedIssue ? issues : changes).get(named.id());
            if (ref == null) continue;
            unresolved.remove(number);
            related.add(repositoryItem);
            related.add(ref.itemId());
            String how = closing.contains(number) ? "closesOnMerge" : "mentions";
            if (!(named instanceof NamedIssue issue)) {
                linked.add(Item.numberOnly(number, how, true));
                continue;
            }
            var author = issue.author();
            if (issue.erased() || (author != null && !consent.mayRead(author, provider))) {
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
                    issue.title(),
                    issue.state(),
                    issue.createdAt(),
                    issue.closedAt(),
                    issue.url(),
                    issue.labels()));
            texts.add(new Text(
                    number,
                    "# " + issue.title() + "\n\n" + Objects.requireNonNullElse(issue.body(), ""),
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
