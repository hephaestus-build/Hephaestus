package de.tum.cit.aet.hephaestus.work.integrations.gitlab.common;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabMembershipEvidence.Grant;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabMembershipEvidence.Source;
import java.time.Instant;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class GitLabMembershipEvidenceTest extends BaseUnitTest {
    private static final long PERSON = 7L;
    private static final Instant ENDS = Instant.parse("2027-03-01T00:00:00Z");

    @Test
    void shouldNameTheGroupAndTheEndWhenOneRelationGivesTheRole() {
        var evidence = new GitLabMembershipEvidence(Map.of(
                "DIRECT", Map.of(PERSON, grant("REPORTER", 40L, null)),
                "INHERITED", Map.of(PERSON, grant("DEVELOPER", 41L, ENDS))));

        assertThat(evidence.source(PERSON, "DEVELOPER", true)).isEqualTo(new Source("INHERITED", 41L, ENDS));
        assertThat(evidence.source(PERSON, "REPORTER", true)).isEqualTo(new Source("DIRECT", 40L, null));
    }

    @Test
    void shouldNameNoSourceWhenTwoRelationsGiveTheSameRoleOrNoneDoes() {
        var evidence = new GitLabMembershipEvidence(Map.of(
                "DIRECT", Map.of(PERSON, grant("DEVELOPER", 40L, null)),
                "INHERITED", Map.of(PERSON, grant("DEVELOPER", 41L, ENDS))));

        assertThat(evidence.source(PERSON, "DEVELOPER", true)).isNull();
        assertThat(evidence.source(PERSON, "OWNER", true)).isNull();
    }

    private static Grant grant(String role, long group, @Nullable Instant expiresAt) {
        return new Grant(
                GitLabUserLookup.of("gid://gitlab/User/7", "alice", "Alice", null, null, null),
                role,
                30,
                group,
                expiresAt);
    }
}
