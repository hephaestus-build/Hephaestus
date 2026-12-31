package de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.ReviewDecision;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class GitLabGeneralWordsTest extends BaseUnitTest {

    @ParameterizedTest
    @CsvSource({
        ",success,",
        "abc,,NO_PIPELINE",
        "abc,success,SUCCESS",
        "abc,failed,FAILURE",
        "abc,canceled,CANCELLED",
        "abc,canceling,CANCELLED",
        "abc,skipped,SKIPPED",
        "abc,running,PENDING",
        "abc,waiting_for_resource,PENDING",
        "abc,unknown,PENDING"
    })
    void pipeline(@Nullable String sha, @Nullable String status, @Nullable CheckState expected) {
        assertThat(GitLabGeneralWords.checks(sha, status)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
        ",,",
        "mergeable,CLEAN,true",
        "broken_status,UNSTABLE,false",
        "ci_must_pass,UNSTABLE,false",
        "ci_still_running,UNSTABLE,false",
        "conflict,DIRTY,false",
        "need_rebase,DIRTY,false",
        "not_approved,BLOCKED,false",
        "blocked_status,BLOCKED,false",
        "policies_denied,BLOCKED,false",
        "requested_changes,BLOCKED,false",
        "not_open,BEHIND,false",
        "checking,UNKNOWN,",
        "approvals_syncing,UNKNOWN,",
        "unchecked,UNKNOWN,",
        "preparing,UNKNOWN,",
        "unknown,UNKNOWN,false"
    })
    void merge(@Nullable String status, @Nullable String state, @Nullable Boolean ready) {
        assertThat(GitLabGeneralWords.mergeState(status)).isEqualTo(state);
        assertThat(GitLabGeneralWords.mergeable(status)).isEqualTo(ready);
    }

    @ParameterizedTest
    @CsvSource({
        "checking,false,true,true,",
        "approvals_syncing,false,true,true,",
        ",false,,true,",
        "requested_changes,false,true,true,CHANGES_REQUESTED",
        ",true,true,true,CHANGES_REQUESTED",
        ",false,true,true,APPROVED",
        ",false,true,false,REVIEW_REQUIRED",
        ",false,false,true,REVIEW_REQUIRED"
    })
    void review(
            @Nullable String status,
            boolean changes,
            @Nullable Boolean approved,
            boolean standing,
            @Nullable ReviewDecision expected) {
        assertThat(GitLabGeneralWords.reviewDecision(status, changes, approved, standing))
                .isEqualTo(expected);
    }
}
