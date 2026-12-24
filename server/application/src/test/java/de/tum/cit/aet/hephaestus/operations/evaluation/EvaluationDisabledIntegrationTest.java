package de.tum.cit.aet.hephaestus.operations.evaluation;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.platform.evaluation.ConditionalOnEvaluation;
import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationClockStep;
import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationObservations;
import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationProperties;
import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationWork;
import de.tum.cit.aet.hephaestus.platform.time.ControlledClock;
import de.tum.cit.aet.hephaestus.testconfig.ApiWebTestClient;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.test.web.reactive.server.WebTestClient;

/** The test profile names a collector for the evaluation, so only the missing switch keeps the evaluation out. */
class EvaluationDisabledIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ApplicationContext context;

    @Autowired
    private Environment environment;

    @Autowired
    private WebTestClient http;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationEntryService entries;

    @Test
    void shouldLeaveTheClockAndRecordReadsAloneWhenEvaluationIsDisabled() {
        assertThat(environment.getProperty("hephaestus.evaluation.controlled-clock.collector-url"))
                .isNotBlank();
        assertThat(context.getBeansWithAnnotation(ConditionalOnEvaluation.class))
                .isEmpty();
        assertThat(context.getBeansOfType(ControlledClock.class)).isEmpty();
        assertThat(context.getBeansOfType(EvaluationProperties.class)).isEmpty();
        assertThat(context.getBeansOfType(EvaluationObservations.class)).isEmpty();
        assertThat(context.getBeansOfType(EvaluationWork.class)).isEmpty();
        assertThat(context.getBeansOfType(EvaluationWork.Workspaces.class)).isEmpty();
        assertThat(context.getBeansOfType(EvaluationClockStep.class)).isEmpty();
        long workspace = workspaces
                .save(TestEntities.activeWorkspace("evaluation-off-" + UUID.randomUUID()))
                .getId();
        long account = EvaluationFixtures.developer(accounts, identities, providers);
        var conversation = conversations.findOrCreateMain(workspace, account);
        var entry = entries.append(workspace, conversation.getId(), ConversationLedgerFixtures.hephaestus("Stored"));
        assertThat(entries.find(workspace, entry.getId())).isPresent();

        request("/clock", Map.of("instant", "2030-01-01T00:00:00Z"));
        request("/settle", Map.of("timeoutMillis", 10));
    }

    private void request(String path, Map<String, ?> body) {
        http.post()
                .uri(ApiWebTestClient.root(context, "/internal/evaluation" + path))
                .headers(h -> h.setBearerAuth("mock-jwt-admin-1"))
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody();
    }
}
