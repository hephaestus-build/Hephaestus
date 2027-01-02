package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The order in which a purge runs its cleanup owners. {@link WorkspacePurgeContributor#getOrder()} sets it, and the
 * injected order, which {@code @Order} sets, only breaks ties. So the mentor cleanup's place does not depend on the
 * bean order.
 */
class WorkspacePurgeOrderIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private List<WorkspacePurgeContributor> contributors;

    /**
     * The inbox goes first, as its handlers lock an event before its rows. The feedback goes
     * before the connections, whose end refuses an unsettled comment. The Slack content eraser takes the channels
     * and the context fence before the mentor rows. The mentor rows go before a review or a team deletion could cascade
     * into them (transactions.mdx § 6). The Workflows go right after the reviews that pin them, and then the Learning
     * entries that their questions name.
     * The outbox actions go after the rows that they serve, as in the lock order.
     */
    @Test
    void shouldEraseTheMentorRowsAfterTheSlackEraserAndBeforeTheReviewsAndTeamsWhateverTheBeanOrder() {
        var reversed = new ArrayList<>(contributors);
        Collections.reverse(reversed);

        for (var injected : List.of(contributors, reversed)) {
            assertThat(names(WorkspaceDataPurge.purgeOrder(injected)))
                    .containsSubsequence(
                            "ConsumerInboxPurge",
                            "WorkspaceFeedbackPurgeAdapter",
                            "ConnectionPurgeContributor",
                            "SlackPurgeContributor",
                            "PracticesWorkspacePurgeAdapter",
                            "WorkflowWorkspacePurgeContributor",
                            "LearningWorkspacePurgeContributor",
                            "ActionPurgeContributor");
            assertThat(names(WorkspaceDataPurge.purgeOrder(injected)))
                    .containsSubsequence("PracticesWorkspacePurgeAdapter", "ItemEventEvidenceErasure");
            assertThat(names(WorkspaceDataPurge.purgeOrder(injected)))
                    .as("the submitted versions are locked before the sweep deletes them")
                    .containsSubsequence("WorkspaceFeedbackPurgeAdapter", "OwnerRowsPurgeContributor");
        }
    }

    private static List<String> names(List<WorkspacePurgeContributor> order) {
        return order.stream()
                .map(contributor -> AopUtils.getTargetClass(contributor).getSimpleName())
                .toList();
    }
}
