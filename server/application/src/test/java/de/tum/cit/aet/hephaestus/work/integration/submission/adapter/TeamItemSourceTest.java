package de.tum.cit.aet.hephaestus.work.integration.submission.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemSource;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.integration.submission.TeamItemVersionRepository;
import de.tum.cit.aet.hephaestus.work.integration.submission.TeamItemVersionRepository.SnapshotLine;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** What the team source makes of stored rows that a submission does not write today. */
class TeamItemSourceTest extends BaseUnitTest {

    private static final long WORKSPACE = 7;
    private static final long TEAM_ITEM = 11;
    private static final ItemKind BOARD = new ItemKind("team.board");
    private static final UUID VERSION = UUID.fromString("0b6cf3a5-3e4e-4c3f-9d0a-6d2f1b8e1c11");

    private final TeamItemVersionRepository versions = mock(TeamItemVersionRepository.class);
    private TeamItemSource source;
    private ItemSnapshot pinned;

    private record Line(
            String getSnapshotKey,
            String getRole,
            String getLimitations,
            @Nullable String getText,
            @Nullable Integer getFirstLine,
            @Nullable Integer getLastLine)
            implements SnapshotLine {}

    @BeforeEach
    void setUp() {
        source = new TeamItemSource(versions, JsonMapper.builder().build(), Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
        var item = new ItemRef(WORKSPACE, 3, BOARD, TEAM_ITEM, null, null);
        when(versions.findAvailableSequence(WORKSPACE, TEAM_ITEM, "team.board", VERSION))
                .thenReturn(Optional.of(1));
        pinned = source.pin(item, new ItemVersion(VERSION.toString(), null));
    }

    @Test
    void shouldGiveTheElementsSourceNoFileWhenTheMainSnapshotHasNoElements() {
        stored(new Line("main", "MAIN", "[]", null, null, null));

        var capture = source.capture(pinned, ItemSource.recordRequest(TeamItemSource.ELEMENTS, null));

        assertThat(capture.files()).isEmpty();
        assertThat(capture.citableTexts()).isEmpty();
        assertThat(capture.stateOverrides())
                .isEqualTo(Map.of(
                        TeamItemSource.ELEMENTS,
                        new SourceCaptureState.Unavailable(SourceAbsenceReason.EMPTY_NOT_VALID)));
    }

    @Test
    void shouldRefuseStoredLinesWithAGapRatherThanMoveACitation() {
        stored(new Line("main", "MAIN", "[]", "First", 1, 1), new Line("main", "MAIN", "[]", "Third", 3, 3));

        assertStoredRecordInvalid(
                () -> source.capture(pinned, ItemSource.recordRequest(TeamItemSource.ELEMENTS, null)));
    }

    @Test
    void shouldRefuseAnElementWhoseTextHasMoreLinesThanItsStoredRange() {
        stored(new Line("main", "MAIN", "[]", "First\nSecond", 1, 1));

        assertStoredRecordInvalid(
                () -> source.capture(pinned, ItemSource.recordRequest(TeamItemSource.ELEMENTS, null)));
    }

    @Test
    void shouldStageEachSupportingSnapshotUnderItsKey() {
        stored(
                new Line("main", "MAIN", "[]", "Board", 1, 1),
                new Line("research", "SUPPORTING", "[]", "Interview notes\nSecond line", 1, 2));

        var capture = source.capture(pinned, ItemSource.recordRequest(TeamItemSource.SUPPORTING, null));

        assertThat(capture.files()).containsOnlyKeys("inputs/context/supporting/research.txt");
        assertThat(capture.citableTexts())
                .singleElement()
                .satisfies(text -> assertThat(text.path()).isEqualTo("context/supporting/research.txt"));
    }

    @Test
    void shouldRefuseASnapshotKeyThatCannotNameAFile() {
        stored(new Line("../main", "MAIN", "[]", "Board", 1, 1));

        assertStoredRecordInvalid(
                () -> source.capture(pinned, ItemSource.recordRequest(TeamItemSource.ELEMENTS, null)));
    }

    @Test
    void shouldRefuseAVersionWithTwoMainSnapshotsAsAnInvalidStoredRecord() {
        stored(new Line("main", "MAIN", "[]", "Board", 1, 1), new Line("other", "MAIN", "[]", "Board", 1, 1));

        assertStoredRecordInvalid(
                () -> source.capture(pinned, ItemSource.recordRequest(TeamItemSource.ELEMENTS, null)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "[{}]", "[{\"code\": \" \"}]", "not json"})
    void shouldRefuseStoredLimitationsThatDoNotReadAsAnInvalidStoredRecord(String limitations) {
        stored(new Line("main", "MAIN", limitations, "Board", 1, 1));

        assertStoredRecordInvalid(
                () -> source.capture(pinned, ItemSource.recordRequest(TeamItemSource.ELEMENTS, null)));
    }

    @Test
    void shouldNotReadASupportingSnapshotWhenOnlyTheElementsSourceIsCaptured() {
        stored(
                new Line("main", "MAIN", "[]", "Board", 1, 1),
                new Line("../research", "SUPPORTING", "not json", "Notes", 1, 1));

        var capture = source.capture(pinned, ItemSource.recordRequest(TeamItemSource.ELEMENTS, null));

        assertThat(capture.files()).containsOnlyKeys("inputs/context/snapshot/main.txt");
    }

    private void stored(Line... lines) {
        when(versions.findAvailableSnapshotLines(WORKSPACE, TEAM_ITEM, "team.board", VERSION))
                .thenReturn(List.of(lines));
    }

    /** A stored snapshot that Hephaestus wrote itself and cannot read: no retry passes, so the code says so. */
    private static void assertStoredRecordInvalid(Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.STORED_RECORD_INVALID));
    }
}
