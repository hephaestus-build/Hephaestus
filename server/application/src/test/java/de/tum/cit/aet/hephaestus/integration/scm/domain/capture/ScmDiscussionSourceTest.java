package de.tum.cit.aet.hephaestus.integration.scm.domain.capture;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.Issue.UnstoredNotes;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ScmDiscussionSourceTest extends BaseUnitTest {
    @ParameterizedTest
    @CsvSource({
        "GITHUB,,,DISCUSSION_NOT_READ_WHOLE",
        "GITHUB,,NONE,DISCUSSION_NOT_READ_WHOLE",
        "GITHUB,,INTERNAL,INTERNAL_NOTE",
        "GITHUB,,REFUSED,NOTE_NOT_STORED",
        "GITHUB,false,,DISCUSSION_NOT_READ_WHOLE",
        "GITHUB,false,NONE,DISCUSSION_NOT_READ_WHOLE",
        "GITHUB,false,INTERNAL,INTERNAL_NOTE",
        "GITHUB,false,REFUSED,NOTE_NOT_STORED",
        "GITHUB,true,,",
        "GITHUB,true,NONE,",
        "GITHUB,true,INTERNAL,INTERNAL_NOTE",
        "GITHUB,true,REFUSED,NOTE_NOT_STORED",
        "GITLAB,,,DISCUSSION_NOT_READ_WHOLE",
        "GITLAB,,NONE,DISCUSSION_NOT_READ_WHOLE",
        "GITLAB,,INTERNAL,INTERNAL_NOTE",
        "GITLAB,,REFUSED,NOTE_NOT_STORED",
        "GITLAB,false,,DISCUSSION_NOT_READ_WHOLE",
        "GITLAB,false,NONE,DISCUSSION_NOT_READ_WHOLE",
        "GITLAB,false,INTERNAL,INTERNAL_NOTE",
        "GITLAB,false,REFUSED,NOTE_NOT_STORED",
        "GITLAB,true,,DISCUSSION_NOT_READ_WHOLE",
        "GITLAB,true,NONE,",
        "GITLAB,true,INTERNAL,INTERNAL_NOTE",
        "GITLAB,true,REFUSED,NOTE_NOT_STORED"
    })
    void shouldExplainCoverageForEveryStoredDiscussionState(
            IntegrationKind kind, @Nullable Boolean whole, @Nullable UnstoredNotes notes, @Nullable String limitation) {
        assertThat(ScmDiscussionSource.limitation(kind, whole, notes)).isEqualTo(limitation);
    }
}
