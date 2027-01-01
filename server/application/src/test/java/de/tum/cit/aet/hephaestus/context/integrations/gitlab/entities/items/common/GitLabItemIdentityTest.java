package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.metrics.GitLabMetrics;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Locale;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class GitLabItemIdentityTest extends BaseUnitTest {

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final GitLabItemIdentity identity = new GitLabItemIdentity(meters);

    @Test
    void shouldRegisterEveryPathAtZeroBeforeTheFirstRefusal() {
        for (GitLabItemIdentity.Path path : GitLabItemIdentity.Path.values()) {
            assertThat(refusals(path)).as(path.name()).isZero();
        }
    }

    @Test
    void shouldCountARefusalOnlyOnItsPath() {
        assertThat(identity.refuses(GitLabItemIdentity.Path.MERGE_REQUEST_SYNC, 1L, 5, 1001L, 2002L))
                .isTrue();

        assertThat(refusals(GitLabItemIdentity.Path.MERGE_REQUEST_SYNC)).isOne();
        assertThat(refusals(GitLabItemIdentity.Path.ISSUE_SYNC)).isZero();
    }

    @Test
    void shouldNeitherRefuseNorCountTheSameItem() {
        assertThat(identity.refuses(GitLabItemIdentity.Path.ISSUE_WEBHOOK, 1L, 5, 1001L, 1001L))
                .isFalse();

        assertThat(refusals(GitLabItemIdentity.Path.ISSUE_WEBHOOK)).isZero();
    }

    private double refusals(GitLabItemIdentity.Path path) {
        return meters.get(GitLabMetrics.SCM_ITEM_IDENTITY_REFUSALS)
                .tag("provider", "gitlab")
                .tag("path", path.name().toLowerCase(Locale.ROOT))
                .counter()
                .count();
    }
}
