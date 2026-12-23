package de.tum.cit.aet.hephaestus.work.scm.domain.workdir;

import static de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitFetchFailures.outage;
import static de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitFetchFailures.refused;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.connections.provider.GitRefusal.Reason;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager.RepositoryFetchException;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class GitFetchErrorTest extends BaseUnitTest {
    static Stream<Arguments> failures() {
        return Stream.of(
                Arguments.of(refused(Reason.CREDENTIAL), "GitHub refused the credential of this connection", true),
                Arguments.of(refused(Reason.REPOSITORY), "this connection has no access to the repository", true),
                Arguments.of(
                        refused(Reason.GIT_PERMISSION),
                        "this connection can use the API but not Git. Check the permission",
                        true),
                Arguments.of(
                        refused(Reason.UNKNOWN),
                        "GitHub refused the fetch and gave no clear reason. The next sync tries again",
                        false),
                Arguments.of(outage(), "the fetch did not finish. The next sync tries again", false));
    }

    @ParameterizedTest
    @MethodSource("failures")
    void shouldTellAnAdminWhatToDo(RepositoryFetchException failure, String text, boolean needsAttention) {
        assertThat(GitFetchError.text(failure, "GitHub", "the permission"))
                .isEqualTo("Could not fetch commits: " + text);
        assertThat(GitFetchError.needsAttention(failure)).isEqualTo(needsAttention);
    }
}
