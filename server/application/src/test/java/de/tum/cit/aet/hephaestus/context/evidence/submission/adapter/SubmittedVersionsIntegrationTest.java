package de.tum.cit.aet.hephaestus.context.evidence.submission.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SubmittedVersions.Ref;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SubmittedVersions.State;
import de.tum.cit.aet.hephaestus.reviews.review.BoardStorageData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** What the reviews learn about a version of a board: whether it still exists, and its number. */
class SubmittedVersionsIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private SubmittedVersions versions;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private BoardStorageData boards;

    @Autowired
    private TransactionTemplate transactions;

    @Test
    void shouldAnswerForAVersionOnlyOfItsOwnBoardAndWorkspace() {
        var course = data.scenario();
        long student = Objects.requireNonNull(course.account().getId());
        long workspace = Objects.requireNonNull(course.workspace().getId());
        long board = BoardRows.board(workspace);
        var first = new Ref(board, boards.version(course.workspace(), board, student));
        var second = new Ref(board, boards.version(course.workspace(), board, student));
        var expired = new Ref(board, boards.version(course.workspace(), board, student));
        boards.expire(expired.versionId());
        var unknown = new Ref(board, UUID.randomUUID());
        var otherBoard = new Ref(BoardRows.board(workspace), first.versionId());
        var all = List.of(first, second, expired, unknown, otherBoard);
        long elsewhere = Objects.requireNonNull(data.scenario().workspace().getId());

        assertThat(versions.states(workspace, all))
                .isEqualTo(Map.of(
                        first,
                        State.AVAILABLE,
                        second,
                        State.AVAILABLE,
                        expired,
                        State.ENDED,
                        unknown,
                        State.ENDED,
                        otherBoard,
                        State.ENDED));
        assertThat(versions.states(elsewhere, all).values()).containsOnly(State.ENDED);
        assertThat(versions.numbers(workspace, List.of(first, second, unknown, otherBoard)))
                .isEqualTo(Map.of(first, 1, second, 2));
        assertThat(versions.numbers(elsewhere, all)).isEmpty();
        assertThat(hold(workspace, first)).isEqualTo(State.AVAILABLE);
        assertThat(hold(workspace, expired)).isEqualTo(State.ENDED);
        assertThat(hold(elsewhere, first)).isEqualTo(State.ENDED);
    }

    private State hold(long workspace, Ref version) {
        return Objects.requireNonNull(transactions.execute(status -> versions.hold(workspace, version)));
    }
}
