package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Hephaestus asks no provider anything for a workspace that is not active. The exceptions are each a
 * {@link ConnectionPurpose}, and this lists every place that names one. Only the settings of a tool allow one.
 */
class InactiveWorkspaceArchTest extends HephaestusArchitectureTest {
    @Test
    void shouldReachAProviderForAnInactiveWorkspaceOnlyFromTheListedCallers() {
        assertThat(classes.stream()
                        .filter(type -> !type.isEquivalentTo(ConnectionPurpose.class))
                        .flatMap(InactiveWorkspaceArchTest::purposes))
                .containsExactlyInAnyOrder(
                        "PERSON_ERASURE: SlackConfig.purposesWhileInactive",
                        "CONSENT_WITHDRAWAL: SlackConfig.purposesWhileInactive",
                        "RESTORE_READBACK: SlackConfig.purposesWhileInactive",
                        "CREDENTIAL_CHECK: SlackConfig.purposesWhileInactive",
                        "CREDENTIAL_CHECK: SlackBotTokenRevocationService.storedToken",
                        "STARTED_WRITE: GitHubAppConfig.purposesWhileInactive",
                        "STARTED_WRITE: GitHubPatConfig.purposesWhileInactive",
                        "STARTED_WRITE: GitLabConfig.purposesWhileInactive",
                        "STARTED_WRITE: GitHubLineNoteWriter.findPosted",
                        "STARTED_WRITE: GitLabLineNoteWriter.findPosted",
                        "STARTED_WRITE: ReviewCommandReplyAdapter.answer",
                        "RESTORE_READBACK: GitHubCredentials.afterRestore",
                        "RESTORE_READBACK: GitLabClient.afterRestore",
                        "PERSON_ERASURE: SlackReplyDeletionAdapter.delete",
                        "PERSON_ERASURE: MentorSlackRetraction.retract",
                        "CONSENT_WITHDRAWAL: SlackInteractivityHandler.confirmSlackOptOut",
                        "RESTORE_READBACK: SlackMessageService.readRestoreMessages",
                        "RESTORE_READBACK: SlackDeliveryMarkers.scan",
                        "RESTORE_READBACK: MentorSlackEffectAdapter.check",
                        "RESTORE_READBACK: SlackJoinAdapter.check");
        assertThat(classes.get(SlackMessageService.class).getAccessesToSelf().stream()
                        .filter(access -> access.getTarget().getName().equals("readRestoreMessages"))
                        .filter(access -> inProduction(access.getOriginOwner()))
                        .map(InactiveWorkspaceArchTest::caller))
                .containsOnly("SlackPostAdapter.checkHistory");
    }

    private static Stream<String> purposes(JavaClass type) {
        return type.getFieldAccessesFromSelf().stream()
                .filter(access -> access.getTargetOwner().isEquivalentTo(ConnectionPurpose.class))
                .filter(access -> !access.getTarget().getName().equals(ConnectionPurpose.WORK.name()))
                .map(access -> access.getTarget().getName() + ": " + caller(access))
                .distinct();
    }

    private static String caller(JavaAccess<?> access) {
        return access.getOriginOwner().getSimpleName() + "."
                + access.getOrigin().getName();
    }
}
