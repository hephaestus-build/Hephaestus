package de.tum.cit.aet.hephaestus.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspacePurgeContributor;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The order in which a purge runs its cleanup owners. Only {@link WorkspacePurgeContributor#getOrder()} sets it, so the
 * order of the injected beans and their {@code @Order} change nothing.
 */
class WorkspacePurgeOrderIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private List<WorkspacePurgeContributor> contributors;

    /**
     * The inbox goes first, as its handlers lock an event before its rows. The Slack content eraser takes the channels
     * and the context fence before the mentor rows. The mentor rows go before a review or a team deletion could cascade
     * into them (transactions.mdx § 6).
     */
    @Test
    void shouldEraseTheMentorRowsAfterTheSlackEraserAndBeforeTheReviewsAndTeamsWhateverTheBeanOrder() {
        var reversed = new ArrayList<>(contributors);
        Collections.reverse(reversed);

        for (var injected : List.of(contributors, reversed)) {
            assertThat(names(WorkspaceLifecycleService.purgeOrder(injected)))
                    .containsSubsequence(
                            "ConsumerInboxPurge",
                            "ConnectionPurgeContributor",
                            "SlackWorkspacePurgeAdapter",
                            "MentorWorkspaceCleanup",
                            "PracticesWorkspacePurgeAdapter",
                            "ProjectTeamLifecycleAdapter");
        }
    }

    private static List<String> names(List<WorkspacePurgeContributor> order) {
        return order.stream()
                .map(contributor -> AopUtils.getTargetClass(contributor).getSimpleName())
                .toList();
    }
}
