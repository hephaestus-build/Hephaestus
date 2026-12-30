package de.tum.cit.aet.hephaestus.operations.productfeedback;

import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.RETURNS_DEFAULTS;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.actions.integrations.github.productfeedback.GitHubProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.actions.spi.ProductFeedbackIssueUpdates;
import de.tum.cit.aet.hephaestus.actions.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.aimodels.productfeedback.DraftReportRunFixture;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.test.context.bean.override.mockito.MockReset;

/** Only filing tests script GitHub. All other calls go to the production adapter. */
@Configuration(proxyBeanMethods = false)
@Profile("test")
@ConditionalOnServerRole
@ConditionalOnProperty(name = RuntimeRole.AGENT_ENABLED_PROPERTY, havingValue = "false")
@Import(DraftReportRunFixture.class)
class FilingTestConfiguration {
    private volatile boolean capturing;

    void capture(boolean enabled) {
        capturing = enabled;
    }

    @Bean
    @Primary
    ProductFeedbackIssues filingIssues(GitHubProductFeedbackIssues github) {
        return destination(ProductFeedbackIssues.class, github);
    }

    @Bean
    @Primary
    ProductFeedbackIssueUpdates filingUpdates(GitHubProductFeedbackIssues github) {
        return destination(ProductFeedbackIssueUpdates.class, github);
    }

    private <T> T destination(Class<T> type, T github) {
        var real = delegatesTo(github);
        return mock(
                type,
                MockReset.after().defaultAnswer(call -> capturing ? RETURNS_DEFAULTS.answer(call) : real.answer(call)));
    }
}
