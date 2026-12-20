package de.tum.cit.aet.hephaestus.mentor.feedback.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.delivery.spi.WorkRestoreTarget;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackBasisRead;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackDeliveryPolicy;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackGate;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackHistoryQueryService;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackLedgerRecorder;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackListReadQuery;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackMarkListener;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackPreparationStore;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackPublicHistory;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackReadService;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackSendQueue;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackStoreService;
import de.tum.cit.aet.hephaestus.mentor.feedback.PreviousPracticePageFeedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.decision.FeedbackContentDigest;
import de.tum.cit.aet.hephaestus.mentor.feedback.decision.FeedbackDecisionService;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.PracticePageFeedbackBasis;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.reviews.handler.PublicReviewEligibility;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

@Tag("unit")
class FeedbackDeliveryRoleContextTest {
    private static final Set<Class<?>> CAPTURE_HELPERS = Set.of(
            PublicReviewEligibility.class,
            FeedbackStoreService.class,
            FeedbackSendQueue.class,
            FeedbackContentDigest.class,
            FeedbackGate.class,
            FeedbackHistoryQueryService.class,
            PreviousPracticePageFeedback.class,
            FeedbackDecisionService.class,
            FeedbackPreparationService.class,
            FeedbackCompositionContextService.class,
            PracticePageSupportReader.class,
            PracticePageFeedbackBasis.class,
            FeedbackLedgerRecorder.class,
            FeedbackDeliveryPolicy.class,
            FeedbackPreparationStore.class,
            FeedbackMarkListener.class,
            FeedbackPublicHistory.class,
            RepeatedSummaryCheck.class);

    private static final Set<Class<?>> SERVER_READ_HELPERS =
            Set.of(FeedbackReadService.class, FeedbackBasisRead.class, FeedbackListReadQuery.class);

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(CAPTURE_HELPERS.toArray(Class<?>[]::new))
            .withUserConfiguration(ConversationFeedbackTtlPurger.class)
            .withUserConfiguration(SERVER_READ_HELPERS.toArray(Class<?>[]::new));

    @Test
    void shouldCreateActualPreparationAndHistoryHelpersOnTheServer() {
        var dependencies = new LinkedHashSet<Class<?>>();
        var helpers = new LinkedHashSet<>(CAPTURE_HELPERS);
        helpers.addAll(SERVER_READ_HELPERS);
        helpers.forEach(type -> Arrays.stream(type.getDeclaredConstructors()[0].getParameterTypes())
                // Spring supplies Optional.empty() when the wrapped bean is absent.
                .filter(dependency -> dependency != Optional.class && !helpers.contains(dependency))
                .forEach(dependencies::add));
        ApplicationContextRunner configured = runner;
        for (Class<?> dependency : dependencies) configured = withMock(configured, dependency);
        configured.withPropertyValues(RuntimeRole.SERVER_PROPERTY + "=true").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(WorkRestoreTarget.class);
            CAPTURE_HELPERS.forEach(type -> assertThat(context).hasSingleBean(type));
            assertThat(context).hasSingleBean(ConversationFeedbackTtlPurger.class);
            SERVER_READ_HELPERS.forEach(type -> assertThat(context).hasSingleBean(type));
        });
    }

    private static <T> ApplicationContextRunner withMock(ApplicationContextRunner context, Class<T> type) {
        return context.withBean(type, () -> mock(type));
    }
}
