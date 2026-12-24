package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class MentorReviewIntakePassTest {
    /** The mentor may not read the constant of the review files, so this test keeps both times equal. */
    @Test
    void shouldEndAPersonsReviewWhenItsInputsAreNoLongerKept() {
        assertThat(MentorReviewIntakePass.PERSONAL_LIFETIME).isEqualTo(JobEvidenceFiles.TRACE_RETENTION);
    }
}
