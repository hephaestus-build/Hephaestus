package de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.LinkedWorkItemContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ReviewThreadContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** The sections of a pull request that read the same on GitHub and on GitLab. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ChangeSections {
    private static final int MAX_SECTION_BYTES = 16 * 1024 * 1024;
    private static final int DECISIONS = 50;
    private final ObjectMapper mapper;

    /** The connection, the grant and the version that an entry's identity depends on. */
    public record Place(String connection, String grant, ItemVersion version) {
        public SourceOperations.Entry entry(
                SourceKind kind, String path, String text, @Nullable String author, List<PersonIdentity> writers) {
            String source = ScmVersion.ofContentDigest(connection, grant, kind.value(), path, text)
                    .value();
            return new SourceOperations.Entry(
                    source, version.value(), path, text, author, null, null, List.of(), kind, null, writers);
        }
    }

    /** Says if the author merged the change. The logins of the two people stay out of the record. */
    public static void mergedByAuthor(ObjectNode record, @Nullable Boolean same) {
        if (same == null) record.put("mergedByAuthor", "unknown");
        else record.put("mergedByAuthor", same);
    }

    /** The list of linked issues, then the text of each one that may be read. */
    public SourceOperations.Section issues(Place place, LinkedIssues.Linked linked) {
        var index = new LinkedHashMap<String, Object>();
        index.put("items", linked.items());
        index.put("references", linked.references());
        index.put("unresolved", linked.unresolved());
        index.put("otherRepositories", linked.otherRepositories());
        var entries = new Bounded(linked.gaps(), "linked issues");
        entries.add(place.entry(
                LinkedWorkItemContentSource.KIND,
                "item/issues.json",
                mapper.writeValueAsString(index),
                null,
                linked.writers()));
        for (var text : linked.texts()) {
            var writer = text.writer();
            entries.add(place.entry(
                    LinkedWorkItemContentSource.KIND,
                    "item/issues/" + text.number() + ".md",
                    text.text(),
                    null,
                    writer == null ? List.of() : List.of(writer)));
        }
        return entries.section("issues");
    }

    public SourceOperations.Entry decisions(Place place, List<ChangeDiscussion.Decision> decisions) {
        // The provider keeps the last state of each review. An earlier state of the same review is not in the list.
        String text = mapper.writeValueAsString(Map.of("decisions", decisions, "decisionHistoryComplete", false));
        return place.entry(ReviewThreadContentSource.KIND, "item/decisions.json", text, null, writers(decisions));
    }

    private static List<PersonIdentity> writers(List<ChangeDiscussion.Decision> decisions) {
        return decisions.stream()
                .map(ChangeDiscussion.Decision::writer)
                .distinct()
                .toList();
    }

    /** Each review with its decision, then each thread with its state, its place and its comments. */
    public SourceOperations.Section decisions(Place place, ChangeDiscussion.Said said) {
        var entries = new Bounded(said.gaps().decisions(), "newest reviews and review threads");
        for (int from = 0; from < said.decisions().size(); from += DECISIONS) {
            var part = said.decisions()
                    .subList(from, Math.min(from + DECISIONS, said.decisions().size()));
            var text = mapper.writeValueAsString(Map.of("decisions", part, "decisionHistoryComplete", false));
            entries.add(place.entry(
                    ReviewThreadContentSource.KIND,
                    from == 0 ? "item/decisions.json" : "item/decisions-" + (from / DECISIONS + 1) + ".json",
                    text,
                    null,
                    writers(part)));
        }
        var threads = new LinkedHashMap<String, List<ChangeDiscussion.Inline>>();
        for (var comment : said.inline()) {
            if (comment.thread() != null)
                threads.computeIfAbsent(comment.thread(), _ -> new ArrayList<>())
                        .add(comment);
        }
        int number = 0;
        for (var thread : threads.values()) {
            var first = thread.getFirst();
            ObjectNode record = mapper.createObjectNode();
            record.put("thread", first.thread());
            record.put(
                    "resolution",
                    first.resolution() == null ? null : first.resolution().name());
            record.put(
                    "resolvedAt",
                    first.resolvedAt() == null ? null : first.resolvedAt().toString());
            record.put("outdated", first.outdated());
            record.set("position", mapper.valueToTree(first.position()));
            var remarks = record.putArray("comments");
            for (var comment : thread) {
                var line = remarks.addObject();
                line.put("nativeId", comment.nativeId());
                line.put("author", comment.author());
                line.put("byAuthor", comment.byAuthor());
                line.put("createdAt", comment.createdAt().toString());
                line.put("body", comment.body());
            }
            entries.add(place.entry(
                    ReviewThreadContentSource.KIND,
                    "item/threads/" + ++number + ".json",
                    // On several lines, so that a quote can name one comment.
                    record.toPrettyString(),
                    null,
                    thread.stream()
                            .map(ChangeDiscussion.Inline::writer)
                            .distinct()
                            .toList()));
        }
        return entries.section("decisions");
    }

    public SourceOperations.Section discussion(Place place, ChangeDiscussion.Said said) {
        return discussion(place, PullRequestContentSource.COMMENTS, said);
    }

    /** @param kind the source that allows the comments of this kind of work */
    public SourceOperations.Section discussion(Place place, SourceKind kind, ChangeDiscussion.Said said) {
        var entries = new Bounded(said.gaps().discussion(), "newest comments");
        Stream.concat(said.general().stream(), said.inline().stream())
                .sorted(Comparator.comparing(ChangeDiscussion.Entry::createdAt)
                        .thenComparingLong(ChangeDiscussion.Entry::nativeId))
                .forEach(comment -> entries.add(place.entry(
                        kind,
                        (comment instanceof ChangeDiscussion.Inline ? "item/comments/" : "item/general-comments/")
                                + comment.nativeId() + ".json",
                        mapper.writeValueAsString(comment),
                        comment.author(),
                        List.of(comment.writer()))));
        return entries.section("discussion");
    }

    /** @param checks the runs that the provider listed for {@code head}, or null when none were read */
    public SourceOperations.Section checks(Place place, @Nullable HeadCheckRuns checks, String head, String provider) {
        if (checks == null)
            return new SourceOperations.Section("tests", "partial", List.of(), List.of("The checks of commit " + head));
        var entries = List.of(place.entry(
                PullRequestContentSource.CHECKS,
                "item/checks.json",
                mapper.writeValueAsString(checks),
                null,
                List.of()));
        if (checks.complete()) return new SourceOperations.Section("tests", "complete", entries, List.of());
        var missing = checks.runs().stream()
                .filter(run -> !run.finished())
                .map(run -> "The result of the check \"" + run.name() + "\", which has not finished")
                .collect(Collectors.toCollection(ArrayList::new));
        if (HeadCheckRuns.AWAITING_APPROVAL.equals(checks.limitation()))
            missing.add("The checks that wait for a maintainer to approve them");
        if (missing.isEmpty()) missing.add("Checks that " + provider + " did not return for commit " + head);
        return new SourceOperations.Section("tests", "partial", entries, missing);
    }

    /** One very long discussion must not displace the change from the object that holds all sections. */
    private static final class Bounded {
        private final List<SourceOperations.Entry> entries = new ArrayList<>();
        private final List<String> gaps;
        private final String what;
        private int left = MAX_SECTION_BYTES;
        private int dropped;

        Bounded(List<String> gaps, String what) {
            this.gaps = new ArrayList<>(gaps);
            this.what = what;
        }

        void add(SourceOperations.Entry entry) {
            int bytes = entry.text().getBytes(StandardCharsets.UTF_8).length;
            if (dropped > 0 || bytes > left) dropped++;
            else {
                left -= bytes;
                entries.add(entry);
            }
        }

        SourceOperations.Section section(String scope) {
            if (dropped > 0) gaps.add("The " + dropped + " " + what + ", beyond the size that one review reads");
            return new SourceOperations.Section(scope, gaps.isEmpty() ? "complete" : "partial", entries, gaps);
        }
    }
}
