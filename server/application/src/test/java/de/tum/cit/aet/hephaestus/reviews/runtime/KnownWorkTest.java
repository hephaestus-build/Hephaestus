package de.tum.cit.aet.hephaestus.reviews.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.model.Evidence;
import de.tum.cit.aet.hephaestus.reviews.model.EvidenceUse;
import de.tum.cit.aet.hephaestus.reviews.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.model.Sighting;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRecords;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.problem.SightingRepository;
import de.tum.cit.aet.hephaestus.reviews.result.EvidenceRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.work.evidence.EvidenceWriters.Writers;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Tag("unit")
class KnownWorkTest {
    private static final long WORKSPACE = 7;
    private static final long ITEM = 9;
    private static final long PRACTICE = 5;
    private static final long PERSON = 13;

    private final UUID earlierRun = UUID.randomUUID();
    private final UUID first = UUID.randomUUID();
    private final UUID last = UUID.randomUUID();
    private final UUID told = UUID.randomUUID();
    private final UUID erased = UUID.randomUUID();

    private final ProblemRepository problems = mock(ProblemRepository.class);
    private final SightingRepository sightings = mock(SightingRepository.class);
    private final EvidenceRepository evidence = mock(EvidenceRepository.class);
    private final ReviewTargetRepository targets = mock(ReviewTargetRepository.class);
    private final KnownWork known =
            new KnownWork(new ProblemRecords(problems, sightings), sightings, evidence, targets);

    private final ReviewRun run = new ReviewRun(
            WORKSPACE,
            UUID.randomUUID(),
            RuntimeProtocol.object(),
            RuntimeProtocol.object(),
            earlierRun,
            Instant.EPOCH);
    private final ReviewTarget target = new ReviewTarget(run, PRACTICE, 6, ITEM, PERSON, "AUTHOR");
    private final ObjectNode wire = RuntimeProtocol.object();

    @BeforeEach
    void setUp() {
        when(problems.findOfSubject(WORKSPACE, ITEM, PRACTICE, PERSON, "AUTHOR"))
                .thenReturn(List.of(problem(told), problem(erased)));
        var placed = List.of(placed(told, first, "v1", 1), placed(told, last, "v2", 2), placed(erased, last, "v2", 2));
        when(sightings.findPlaced(eq(WORKSPACE), any())).thenReturn(placed);
        when(sightings.findSeen(anyLong(), any()))
                .thenReturn(List.of(seen(told, "The change has no test."), seen(erased, null)));
        when(evidence.findByWorkspaceIdAndResultIdInOrderByResultIdAscOrdinalAsc(anyLong(), any()))
                .thenReturn(
                        List.of(quote(ITEM, "return 1;"), quote(ITEM + 1, "words of other work"), quote(ITEM, null)));
        when(targets.answered(WORKSPACE, earlierRun)).thenReturn(List.of());
    }

    @Test
    void shouldTellAProblemInTheWordsOfItsLastSighting() {
        known.tell(run, List.of(target), ignored -> wire);

        assertThat(wire).isEqualTo(JsonMapper.shared().readTree("""
                        {"problems": [{"id": "%s", "state": "open", "statement": "The change has no test.",
                          "severity": "MAJOR", "firstSeen": "v1", "lastSeen": "v2",
                          "quotes": [{"source": "src/A.java", "revision": "v2", "from": 3, "to": 3,
                            "quote": "return 1;"}]}]}
                        """.formatted(told)));
    }

    /** The statement rests on all quotes of the problem. The run gets neither the ended one nor the one of other work. */
    @Test
    void shouldNameTheWritersOfEveryQuoteThatTheProblemRestsOn() {
        var ended = quote(ITEM, null, "writer of the ended quote", null);
        var elsewhere = quote(ITEM + 1, "words of other work", null, 21L);
        when(evidence.findByWorkspaceIdAndResultIdInOrderByResultIdAscOrdinalAsc(anyLong(), any()))
                .thenReturn(List.of(quote(ITEM, "return 1;"), ended, elsewhere));

        assertThat(known.tell(run, List.of(target), ignored -> wire))
                .isEqualTo(new Writers(Set.of("writer of the ended quote"), Set.of(21L)));
    }

    @Test
    void shouldTellWhatTheEarlierRunSaidAboutTheSameTargetOnly() {
        var before = answered(PERSON);
        var ofAnother = answered(PERSON + 1);
        when(targets.answered(WORKSPACE, earlierRun)).thenReturn(List.of(ofAnother, before));

        known.tell(run, List.of(target), ignored -> wire);

        assertThat(wire.path("earlier"))
                .isEqualTo(JsonMapper.shared().readTree("""
                        {"run": "%s", "target": "%s", "revision": "v2", "problems": ["%s"]}
                        """.formatted(earlierRun, before.getTarget(), told)));
    }

    private static Problem problem(UUID id) {
        return Problem.builder()
                .id(id)
                .workspaceId(WORKSPACE)
                .key(id.toString())
                .build();
    }

    private static SightingRepository.Placed placed(UUID problem, UUID result, String revision, long at) {
        var row = mock(SightingRepository.Placed.class);
        when(row.getProblemId()).thenReturn(problem);
        when(row.getResultId()).thenReturn(result);
        when(row.getSeen()).thenReturn(true);
        when(row.getRevision()).thenReturn(revision);
        when(row.getWorkflowKey()).thenReturn("default");
        when(row.getOrderedAt()).thenReturn(Instant.ofEpochSecond(at));
        when(row.getRecordedAt()).thenReturn(Instant.ofEpochSecond(at));
        when(row.getReviewId()).thenReturn(result);
        return row;
    }

    private Sighting seen(UUID problem, @Nullable String statement) {
        return Sighting.builder()
                .workspaceId(WORKSPACE)
                .problemId(problem)
                .resultId(last)
                .seen(true)
                .severity(Severity.MAJOR)
                .statement(statement)
                .build();
    }

    private Evidence quote(long item, @Nullable String text) {
        return quote(item, text, null, null);
    }

    private Evidence quote(long item, @Nullable String text, @Nullable String writer, @Nullable Long account) {
        return Evidence.builder()
                .id(UUID.randomUUID())
                .workspaceId(WORKSPACE)
                .resultId(last)
                .problemId(told)
                .use(EvidenceUse.CLAIM)
                .itemId(item)
                .revision("v2")
                .source("scm.pull-request.diff")
                .path("src/A.java")
                .from(3)
                .to(3)
                .quote(text)
                .writerKeys(writer == null ? null : new String[] {writer})
                .writerAccountIds(account == null ? null : new Long[] {account})
                .digest("0".repeat(64))
                .build();
    }

    private ReviewTargetRepository.Answered answered(long person) {
        var row = mock(ReviewTargetRepository.Answered.class);
        when(row.getTarget()).thenReturn(UUID.randomUUID());
        when(row.getPractice()).thenReturn(PRACTICE);
        when(row.getPerson()).thenReturn(person);
        when(row.getRole()).thenReturn("AUTHOR");
        when(row.getResult()).thenReturn(last);
        when(row.getRevision()).thenReturn("v2");
        return row;
    }
}
