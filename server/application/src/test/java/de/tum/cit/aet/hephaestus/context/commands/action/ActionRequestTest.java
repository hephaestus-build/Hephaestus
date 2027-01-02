package de.tum.cit.aet.hephaestus.context.commands.action;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailAdapter;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.Arrays;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.node.JsonNodeFactory;

class ActionRequestTest extends BaseUnitTest {
    @Test
    void shouldRejectMissingAndMismatchedRestoreScopes() {
        var constructor = Arrays.stream(ActionRequest.class.getDeclaredConstructors())
                .filter(one -> one.getParameterCount() == 11)
                .findFirst()
                .orElseThrow();
        assertThatThrownBy(() -> constructor.newInstance(
                        SlackMessageAdapter.NOTICE,
                        1L,
                        "lane",
                        "key",
                        "delivery",
                        JsonNodeFactory.instance.objectNode(),
                        null,
                        3,
                        null,
                        null,
                        null))
                .hasCauseInstanceOf(IllegalArgumentException.class);
        assertThatIllegalArgumentException()
                .isThrownBy(() -> request(SlackMessageAdapter.NOTICE, RestoreScope.NotNeeded.INSTANCE));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> request(ActionTestSupport.WORK_COMMENT, new RestoreScope.SourceTime(Instant.EPOCH)));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> request(EmailAdapter.KIND, new RestoreScope.Target("work:1", Instant.EPOCH)));
    }

    @Test
    void shouldRejectFollowUpDataForAnUnknownCheck() {
        assertThatThrownBy(() -> new CheckResult.WithFollowUp(new CheckResult.Unknown(), new RestoreFollowUp.Data() {}))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRejectFollowUpDataForAnUnprovableCheck() {
        assertThatThrownBy(() -> new CheckResult.WithFollowUp(
                        new CheckResult.Unprovable("history-hidden"), new RestoreFollowUp.Data() {}))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldAskForAnOperationOfExactlyACommentOnTheWork() {
        var notNeeded = RestoreScope.NotNeeded.INSTANCE;

        assertThatIllegalArgumentException()
                .isThrownBy(() -> request(ActionTestSupport.WORK_COMMENT, FeedbackSendAction.EDIT, notNeeded));
        assertThatIllegalArgumentException().isThrownBy(() -> request(ActionTestSupport.WORK_COMMENT, null, notNeeded));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> request(EmailAdapter.KIND, FeedbackSendAction.EDIT, notNeeded));
    }

    /** An edit and a removal can repeat, so only a post and its read back name the target of a restore check. */
    @ParameterizedTest
    @EnumSource(
            value = FeedbackSendAction.class,
            names = {"POST", "RETRACT"})
    void shouldAskForATargetOfExactlyTheCommentsThatARestoreChecks(FeedbackSendAction operation) {
        var target = new RestoreScope.Target("work:1", Instant.EPOCH);
        boolean checked = operation == FeedbackSendAction.POST;
        RestoreScope accepted = checked ? target : RestoreScope.NotNeeded.INSTANCE;
        RestoreScope refused = checked ? RestoreScope.NotNeeded.INSTANCE : target;

        assertThat(request(ActionTestSupport.WORK_COMMENT, operation, accepted).restoreScope())
                .isEqualTo(accepted);
        assertThatIllegalArgumentException()
                .isThrownBy(() -> request(ActionTestSupport.WORK_COMMENT, operation, refused));
    }

    private static ActionRequest request(ActionKind kind, RestoreScope scope) {
        return request(kind, ActionTestSupport.fixtureOperation(kind), scope);
    }

    private static ActionRequest request(ActionKind kind, @Nullable FeedbackSendAction operation, RestoreScope scope) {
        return ActionRequest.keyedByIdempotency(
                kind,
                1L,
                "lane",
                "key",
                JsonNodeFactory.instance.objectNode(),
                new ActionRequest.Options(null, 3, null, null, scope, operation));
    }
}
