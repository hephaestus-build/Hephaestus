package de.tum.cit.aet.hephaestus.mentor.checkin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonActFixture;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import java.time.DayOfWeek;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

/**
 * The choices that the conversation offers once. Hephaestus sends no check-in, so an answer that asks for a weekly
 * reflection is refused.
 */
class FirstAgreementIntegrationTest extends RealAuthIntegrationTest {
    private static final String FIRST_AGREEMENT = "/user/first-agreement";
    private static final String CHECK_INS = "/user/check-ins";
    private static final String BERLIN = "Europe/Berlin";

    @Autowired
    private WebTestClient client;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private HephaestusJwtIssuer issuer;

    @Autowired
    private FirstAgreements firstAgreements;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void shouldReadNoAnswerForANewAccount() {
        assertThat(read(token(signup())).answeredAt()).isNull();
    }

    @Test
    void shouldRefuseAReflectionAndWriteNothing() {
        String token = token(signup());

        JsonNode problem = Objects.requireNonNull(put(token, reflection("16:00", BERLIN))
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());

        assertThat(problem.path("label").path("code").asString()).isEqualTo("check-in.rejected.not-available");
        assertThat(read(token).answeredAt()).isNull();
        assertThat(list(token)).isEmpty();
    }

    @Test
    void shouldWriteOnlyTheAnswerForNotNow() {
        long account = signup();
        String token = token(account);

        FirstAgreementAnswerDTO declined = answer(token, Map.of());

        assertThat(declined.weeklyReflection()).isNull();
        assertThat(list(token)).isEmpty();
        assertThat(read(token).answeredAt()).isEqualTo(declined.answeredAt());
        assertThat(accounts.findById(account).orElseThrow().getFirstAgreementAnsweredAt())
                .isEqualTo(declined.answeredAt());
    }

    /** An account that stops being active after its sign-in: the fence refuses the save, and nothing is written. */
    @Test
    void shouldRefuseTheSaveWhenTheAccountIsNoLongerActive() {
        long account = signup();
        String token = token(account);
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", account);
        var request = new AnswerFirstAgreementRequestDTO(null);

        assertThatThrownBy(() -> new TransactionTemplate(transactions)
                        .execute(status -> firstAgreements.answer(PersonActFixture.self(account), request)))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

        jdbc.update("UPDATE account SET status = 'ACTIVE' WHERE id = ?", account);
        assertThat(read(token).answeredAt()).isNull();
        assertThat(list(token)).isEmpty();
    }

    @Test
    void shouldAnswerOnlyForTheSignedInAccount() {
        String token = token(signup());
        long other = signup();

        answer(token, Map.of());

        assertThat(read(token(other)).answeredAt()).isNull();
        assertThat(list(token(other))).isEmpty();
    }

    private static Map<String, Object> reflection(String localTime, String zone) {
        var schedule = new LinkedHashMap<String, Object>();
        schedule.put("weekday", DayOfWeek.FRIDAY.name());
        schedule.put("localTime", localTime);
        schedule.put("timeZone", zone);
        return Map.of("weeklyReflection", schedule);
    }

    private FirstAgreementDTO read(String token) {
        return Objects.requireNonNull(client.get()
                .uri(FIRST_AGREEMENT)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(FirstAgreementDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private FirstAgreementAnswerDTO answer(String token, Map<String, Object> body) {
        return Objects.requireNonNull(put(token, body)
                .expectStatus()
                .isOk()
                .expectBody(FirstAgreementAnswerDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec put(String token, Map<String, Object> body) {
        return client.put()
                .uri(FIRST_AGREEMENT)
                .headers(headers -> headers.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    private List<CheckInDTO> list(String token) {
        return Objects.requireNonNull(client.get()
                .uri(CHECK_INS)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<List<CheckInDTO>>() {})
                .returnResult()
                .getResponseBody());
    }

    private long signup() {
        return Objects.requireNonNull(
                accounts.save(new Account("First agreement developer")).getId());
    }

    private String token(long account) {
        return issuer.issue(account, TokenConstraints.session(null, Instant.now()), null)
                .value();
    }
}
