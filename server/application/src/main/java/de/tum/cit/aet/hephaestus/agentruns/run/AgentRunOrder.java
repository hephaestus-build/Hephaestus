package de.tum.cit.aet.hephaestus.agentruns.run;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * The order of ready runs: the parts of its SQL, which queries use under alias {@code r}, and the whole order over plain
 * values in {@link #offered}. The whole order in SQL is {@link AgentRunRepository#ORDER}, and the runs that it orders are
 * {@link AgentRunRepository#SANDBOX_OFFER}. {@code AgentRunsIntegrationTest} gives the same queues to the SQL and to
 * {@link #offered}.
 *
 * <p>{@link #offered} leaves out {@link AgentRunKind#DIGEST}. It is retired, and no code queues it.
 */
public final class AgentRunOrder {
    private AgentRunOrder() {}

    /** A draft returns its report-specific sandbox while it waits. Its next attempt joins the other due drafts. */
    public static final String DUE_SINCE =
            "GREATEST(r.available_at, CASE WHEN r.kind = 'DRAFT_REPORT' THEN r.deferred_until END)";

    /** Every {@code :agingSeconds} of waiting raises the band, up to the batch band. */
    public static final String EFFECTIVE_BAND = """
            CASE WHEN r.band = 'INTERACTIVE' THEN 0
                 ELSE GREATEST(1, (CASE r.band WHEN 'BATCH' THEN 1 ELSE 2 END)
                      - FLOOR(EXTRACT(EPOCH FROM (clock_timestamp() -\s""" + DUE_SINCE + """
                      )) / :agingSeconds))
            END
            """;

    /**
     * Within the batch band, which work a run is. Every run that is no review measurement ranks 0 and keeps its order of
     * age. Event reviews rank 1 behind it. A scheduled or backfilled review that aged into the batch band ranks 2, behind
     * fresh work. Every other band ranks all of its runs 0. A person's requested review or trial runs in the interactive
     * band.
     */
    public static final String REVIEW_SOURCE = """
            CASE WHEN r.kind <> 'REVIEW' OR (""" + EFFECTIVE_BAND + """
                 ) <> 1 THEN 0
                 WHEN r.band = 'BATCH' THEN 1
                 ELSE 2
            END
            """;

    /**
     * Event reviews go newest first, by when their job was submitted, which a retry keeps. The work of an older one has
     * more likely moved while it waited, and a newer occasion of its item replaces it before it starts. 0 for every
     * other run, which keeps its order of age.
     */
    public static final String EVENT_FRESHNESS = """
            CASE WHEN r.kind = 'REVIEW' AND r.band = 'BATCH'
                 THEN COALESCE((SELECT -EXTRACT(EPOCH FROM fj.submitted_at) FROM review_job fj
                                 WHERE fj.run_id = r.id AND fj.workspace_id = r.workspace_id), 0)
                 ELSE 0
            END
            """;

    /**
     * A run as the order reads it.
     *
     * @param workspaceId the workspace, or {@link AgentRunRef#INSTANCE_SCOPE}
     * @param active whether work of the workspace may start; true for a run without a workspace
     * @param question the place of a turn's question in its conversation; null for every other run
     * @param submittedAt when a review's job was submitted; null for every other run
     */
    record Entry(
            UUID id,
            long workspaceId,
            boolean active,
            String subject,
            AgentRunBand band,
            Instant createdAt,
            @Nullable Long question,
            @Nullable Instant submittedAt,
            AgentRunLife life) {
        Entry with(AgentRunLife next) {
            return new Entry(id, workspaceId, active, subject, band, createdAt, question, submittedAt, next);
        }
    }

    private record Subject(long workspaceId, String key) {
        static Subject of(Entry run) {
            return new Subject(run.workspaceId(), run.subject());
        }
    }

    /**
     * The runs of these kinds that the claim of a sandbox takes next, in its {@link #order}.
     *
     * @param runs every run that has not ended, also the runs of other kinds: they are leased or ahead in a subject
     * @param aging how long a run waits until it rises by one band
     */
    static List<Entry> offered(
            Collection<Entry> runs, Set<AgentRunKind> kinds, AgentRunLife.Time time, Duration aging) {
        Map<Subject, List<Entry>> subjects = runs.stream().collect(Collectors.groupingBy(Subject::of));
        return runs.stream()
                .filter(run -> kinds.contains(run.life().kind())
                        && !run.life().heldByServer()
                        && run.active()
                        && run.life().claimable(time)
                        && firstOfSubject(run, subjects.getOrDefault(Subject.of(run), List.of())))
                .sorted(order(runs, time.now(), aging))
                .toList();
    }

    /**
     * The order of ready runs: by effective band, then the workspace with the fewest leased runs, then the source of a
     * review, then the newest event, then the age.
     */
    static Comparator<Entry> order(Collection<Entry> runs, Instant now, Duration aging) {
        Map<Long, Long> leased = runs.stream()
                .filter(run -> run.life().state() == AgentRunState.LEASED)
                .collect(Collectors.groupingBy(Entry::workspaceId, Collectors.counting()));
        return Comparator.comparingLong((Entry run) -> effectiveBand(run, now, aging))
                .thenComparingLong(run -> leased.getOrDefault(run.workspaceId(), 0L))
                .thenComparingInt(run -> reviewSource(run, now, aging))
                .thenComparing(AgentRunOrder::eventTime, Comparator.reverseOrder())
                .thenComparing(AgentRunOrder::orderAge)
                // PostgreSQL compares the bytes of a UUID unsigned, as its text does. UUID.compareTo does not.
                .thenComparing(run -> run.id().toString());
    }

    /** Whether no run of the subject is leased or queued ahead of this one. A queued one is ahead before it is due. */
    static boolean firstOfSubject(Entry run, Collection<Entry> subject) {
        return subject.stream().filter(other -> !other.id().equals(run.id())).noneMatch(other -> switch (other.life()
                .state()) {
            case LEASED -> true;
            case QUEUED -> ahead(other, run);
            case ENDED -> false;
        });
    }

    /** Two questions keep the order of their conversation, and other runs the order in which they were queued. */
    private static boolean ahead(Entry other, Entry run) {
        if (other.question() != null && run.question() != null) return other.question() < run.question();
        int created = other.createdAt().compareTo(run.createdAt());
        return created < 0
                || (created == 0 && other.id().toString().compareTo(run.id().toString()) < 0);
    }

    private static long effectiveBand(Entry run, Instant now, Duration aging) {
        long risen = Math.floorDiv(Duration.between(dueSince(run), now).toNanos(), aging.toNanos());
        return switch (run.band()) {
            case INTERACTIVE -> 0;
            case BATCH -> Math.max(1, 1 - risen);
            case BACKGROUND -> Math.max(1, 2 - risen);
        };
    }

    private static int reviewSource(Entry run, Instant now, Duration aging) {
        if (run.life().kind() != AgentRunKind.REVIEW || effectiveBand(run, now, aging) != 1) return 0;
        return run.band() == AgentRunBand.BATCH ? 1 : 2;
    }

    private static Instant eventTime(Entry run) {
        boolean event = run.life().kind() == AgentRunKind.REVIEW && run.band() == AgentRunBand.BATCH;
        return event && run.submittedAt() != null ? run.submittedAt() : Instant.EPOCH;
    }

    private static Instant orderAge(Entry run) {
        return switch (run.life().kind()) {
            case REVIEW, DRAFT_REPORT -> dueSince(run);
            case REVIEW_COMPOSE, TURN, DIGEST, ANSWER, FEEDBACK -> run.createdAt();
        };
    }

    private static Instant dueSince(Entry run) {
        Instant available = run.life().availableAt();
        Instant deferred = run.life().deferredUntil();
        return run.life().kind() == AgentRunKind.DRAFT_REPORT && deferred != null && deferred.isAfter(available)
                ? deferred
                : available;
    }
}
