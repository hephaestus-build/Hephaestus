package de.tum.cit.aet.hephaestus.reviews.model;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckProofAccess;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.JsonNodeFactory;

@NullMarked
@Tag("unit")
class CheckTest {

    @Test
    void shouldReadMigratedHistoryOnlyAsHistory() {
        ReviewCheck migrated =
                complete().evidenceVersion(EvidenceVersion.MIGRATED).build();

        assertThat(migrated.facts().carriesCapturedProof()).isFalse();
        assertThat(migrated.isAdmissibleProof()).isFalse();
        assertThat(CheckProofAccess.readsAsHistory(migrated.facts(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isTrue();
        assertThat(CheckProofAccess.readsAsHistory(migrated.facts(), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isTrue();
        assertThat(CheckProofAccess.readsAsHistory(migrated.facts(), SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .isFalse();
        assertThat(migrated.facts().migratedHistory()).isTrue();
    }

    @Test
    void shouldAdmitCapturedProofOnlyWithThePracticeVersionAndTheRevision() {
        ReviewCheck captured = complete().build();

        assertThat(captured.facts().carriesCapturedProof()).isTrue();
        assertThat(captured.isAdmissibleProof()).isTrue();
        assertThat(CheckProofAccess.readsAsHistory(captured.facts(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isFalse();
        assertThat(captured.facts().migratedHistory()).isFalse();

        ReviewCheck withoutPracticeVersion = complete().practiceVersionId(null).build();
        ReviewCheck withoutRevision = complete().revision(null).build();
        assertThat(withoutPracticeVersion.facts().carriesCapturedProof()).isTrue();
        assertThat(withoutPracticeVersion.isAdmissibleProof()).isFalse();
        assertThat(withoutRevision.facts().carriesCapturedProof()).isTrue();
        assertThat(withoutRevision.isAdmissibleProof()).isFalse();
    }

    @Test
    void shouldRefuseCapturedProofWithAPartMissing() {
        assertThat(complete().summary(null).build().facts().carriesCapturedProof())
                .isFalse();
        assertThat(complete().explanation(null).build().facts().carriesCapturedProof())
                .isFalse();
    }

    @Test
    void anEarlierResultWithoutWorkflowFactsStillCarriesItsCapturedProof() {
        var earlier = complete().facts(null).build();
        assertThat(earlier.facts().carriesCapturedProof()).isTrue();
        assertThat(earlier.isAdmissibleProof()).isTrue();
        assertThat(earlier.getFacts()).isNull();
    }

    private static ReviewCheck.ReviewCheckBuilder complete() {
        return ReviewCheck.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .reviewId(UUID.randomUUID())
                .practiceId(2)
                .practiceVersionId(3L)
                .itemId(4)
                .revision("abc123")
                .aboutAccountId(5L)
                .aboutRole("AUTHOR")
                .outcome(CheckOutcome.NOT_MET)
                .summary("Summary")
                .explanation("Explanation")
                .facts(JsonNodeFactory.instance.objectNode())
                .recordedAt(Instant.parse("2026-10-14T12:00:00Z"));
    }
}
