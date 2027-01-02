package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.evidence.EvidenceWriters.Writers;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.About;
import de.tum.cit.aet.hephaestus.reviews.evidence.EvidenceRepository;
import de.tum.cit.aet.hephaestus.reviews.evidence.model.Evidence;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.findings.ProblemRecords;
import de.tum.cit.aet.hephaestus.reviews.findings.ProblemStates;
import de.tum.cit.aet.hephaestus.reviews.findings.model.Finding;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * What a run is told about the work from before: the problems that the item already has for the target's practice and
 * subject, and what the run that it continues said about the same target. The workflow checks each problem as a claim.
 * A problem that cannot be told in the words of a finding is left out: its words ended, or an earlier release recorded
 * no revision for it. Admission still finds such a problem by its key.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class KnownWork {
    // The limits of the runtime's contract, in runtime/src/schema.ts.
    private static final int NAME = 512;
    private static final int STATEMENT = 4000;
    private static final int QUOTE = 4096;

    private final ProblemRecords problems;
    private final FindingRepository findings;
    private final EvidenceRepository evidence;
    private final ReviewTargetRepository targets;

    /**
     * Adds {@code problems} to the wire form of each target, and {@code earlier} where the earlier run answered it.
     *
     * @return whose words the run gets with them. The work can have lost these words, so its own copy need not name them
     */
    Writers tell(ReviewRun run, List<ReviewTarget> held, Function<ReviewTarget, ObjectNode> wire) {
        long workspace = run.getWorkspaceId();
        var earlier = run.getEarlierRunId();
        var answered =
                earlier == null ? List.<ReviewTargetRepository.Answered>of() : targets.answered(workspace, earlier);
        var keys = new HashSet<String>();
        var accounts = new HashSet<Long>();
        for (var target : held) {
            var node = wire.apply(target);
            var told = problems(workspace, target, node.putArray("problems"), keys, accounts);
            answered.stream()
                    .filter(before -> before.getPractice() == target.getPracticeId()
                            && Objects.equals(before.getPerson(), target.getPerson())
                            && Objects.equals(before.getRole(), target.getRole()))
                    .findFirst()
                    .ifPresent(before -> {
                        var last = node.putObject("earlier")
                                .put("run", String.valueOf(earlier))
                                .put("target", before.getTarget().toString())
                                .put("revision", before.getRevision());
                        var named = last.putArray("problems");
                        findings.findSeen(workspace, List.of(before.getCheck())).stream()
                                .map(Finding::requireProblemId)
                                .filter(told::contains)
                                .forEach(problem -> named.add(problem.toString()));
                    });
        }
        return new Writers(keys, accounts);
    }

    private Set<UUID> problems(
            long workspace, ReviewTarget target, ArrayNode into, Set<String> keys, Set<Long> accounts) {
        var tracked = problems.ofSubject(
                workspace, target.getItemId(), target.getPracticeId(), new About(target.getPerson(), target.getRole()));
        var checks = tracked.stream()
                .flatMap(problem -> ProblemStates.lastSeen(problem.history()).stream())
                .map(ProblemStates.Placed::checkId)
                .collect(Collectors.toSet());
        var told = new HashSet<UUID>();
        if (checks.isEmpty()) return told;
        var words = findings.findSeen(workspace, checks);
        var quotes = evidence.findByWorkspaceIdAndCheckIdInOrderByCheckIdAscOrdinalAsc(workspace, checks);
        for (var problem : tracked) {
            var id = problem.problem().getId();
            var first = ProblemStates.firstSeen(problem.history()).orElse(null);
            var last = ProblemStates.lastSeen(problem.history()).orElse(null);
            if (first == null || last == null || !name(first.revision()) || !name(last.revision())) continue;
            var said = words.stream()
                    .filter(finding -> finding.requireProblemId().equals(id)
                            && finding.getCheckId().equals(last.checkId()))
                    .findFirst()
                    .orElseThrow();
            var statement = said.getStatement();
            if (statement == null
                    || statement.isBlank()
                    || statement.length() > STATEMENT
                    || said.getSeverity() == null) continue;
            var node = into.addObject()
                    .put("id", id.toString())
                    .put("state", problem.state().orElseThrow().name().toLowerCase(Locale.ROOT))
                    .put("statement", statement)
                    .put("severity", said.getSeverity().name())
                    .put("firstSeen", first.revision())
                    .put("lastSeen", last.revision());
            quotes(target.getItemId(), id, last.checkId(), quotes, node.putArray("quotes"));
            // The statement rests on every quote of the problem, also on one that is not passed on.
            for (var quote : quotes) {
                if (!last.checkId().equals(quote.getCheckId()) || !id.equals(quote.getProblemId())) continue;
                if (quote.getWriterKeys() != null) keys.addAll(List.of(quote.getWriterKeys()));
                if (quote.getWriterAccountIds() != null) accounts.addAll(List.of(quote.getWriterAccountIds()));
            }
            told.add(id);
        }
        return told;
    }

    /**
     * The quotes of the reviewed item itself. A quote of other work stays out, because nothing here asks whether this
     * run may read that work. A quote whose text ended has nothing to tell. The source of an old quote is not pinned
     * now, so it is named by its path, and an answer cannot cite it.
     */
    private static void quotes(long item, UUID problem, UUID check, Collection<Evidence> all, ArrayNode into) {
        for (var quote : all) {
            var from = quote.getFrom();
            var to = quote.getTo();
            var text = quote.getQuote();
            if (!check.equals(quote.getCheckId())
                    || !problem.equals(quote.getProblemId())
                    || !Objects.equals(quote.getItemId(), item)
                    || text == null
                    || text.isBlank()
                    || text.length() > QUOTE
                    || !name(quote.getRevision())
                    || from == null
                    || to == null
                    || from < 1
                    || to < from) continue;
            var path = quote.getPath();
            into.addObject()
                    .put("source", name(path) ? path : quote.getSource())
                    .put("revision", quote.getRevision())
                    .put("from", from)
                    .put("to", to)
                    .put("quote", text);
        }
    }

    private static boolean name(@Nullable String value) {
        return value != null
                && !value.isBlank()
                && value.length() <= NAME
                && value.chars().noneMatch(Character::isISOControl);
    }
}
