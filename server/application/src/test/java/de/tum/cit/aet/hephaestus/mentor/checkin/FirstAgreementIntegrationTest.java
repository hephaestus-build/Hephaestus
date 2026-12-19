package de.tum.cit.aet.hephaestus.mentor.checkin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.core.auth.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.core.auth.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonActFixture;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import java.time.DayOfWeek;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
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

/**
 * The choices that the conversation offers once: one answer writes every accepted item and the answer in one
 * transaction, and a save never adds a weekly reflection while one is running.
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
    void shouldWriteTheReflectionAndTheAnswerInOneSave() {
        long account = signup();
        String token = token(account);

        FirstAgreementAnswerDTO saved = answer(token, reflection("16:00", BERLIN));

        CheckInDTO reflection = Objects.requireNonNull(saved.weeklyReflection());
        assertThat(reflection.state()).isEqualTo(CheckInState.ACTIVE);
        assertThat(reflection.aboutGoal()).isFalse();
        assertThat(reflection.weekday()).isEqualTo(DayOfWeek.FRIDAY);
        assertThat(reflection.localTime()).isEqualTo("16:00");
        assertThat(list(token)).extracting(CheckInDTO::id).containsExactly(reflection.id());
        assertThat(read(token).answeredAt()).isNotNull();
        assertThat(accounts.findById(account).orElseThrow().getFirstAgreementAnsweredAt())
                .isEqualTo(saved.answeredAt());
    }

    /** A retry, a lost response or a second tab saves again: the account still keeps one running reflection. */
    @Test
    void shouldKeepOneRunningReflectionWhenTheChoicesAreSavedTwice() {
        String token = token(signup());
        CheckInDTO first = Objects.requireNonNull(
                answer(token, reflection("16:00", BERLIN)).weeklyReflection());

        CheckInDTO second = Objects.requireNonNull(
                answer(token, reflection("09:00", "Asia/Tokyo")).weeklyReflection());

        assertThat(second.id()).isEqualTo(first.id());
        assertThat(second.localTime()).isEqualTo("16:00");
        assertThat(list(token)).extracting(CheckInDTO::id).containsExactly(first.id());
    }

    /** A paused reflection still runs: saving returns it and adds none. */
    @Test
    void shouldReturnAPausedReflectionInsteadOfAddingOne() {
        String token = token(signup());
        CheckInDTO paused = patchState(token, createReflection(token), "PAUSED", 1);

        CheckInDTO saved = Objects.requireNonNull(
                answer(token, reflection("16:00", BERLIN)).weeklyReflection());

        assertThat(saved.id()).isEqualTo(paused.id());
        assertThat(saved.state()).isEqualTo(CheckInState.PAUSED);
        assertThat(list(token)).hasSize(1);
    }

    /** Stop is final, and a new reflection is its reverse. */
    @Test
    void shouldAddANewReflectionBesideAStoppedOne() {
        String token = token(signup());
        CheckInDTO stopped = patchState(token, createReflection(token), "STOPPED", 1);

        CheckInDTO saved = Objects.requireNonNull(
                answer(token, reflection("16:00", BERLIN)).weeklyReflection());

        assertThat(saved.id()).isNotEqualTo(stopped.id());
        assertThat(saved.state()).isEqualTo(CheckInState.ACTIVE);
        assertThat(list(token)).hasSize(2);
    }

    @Test
    void shouldWriteOnlyTheAnswerForNotNow() {
        String token = token(signup());

        FirstAgreementAnswerDTO declined = answer(token, Map.of());

        assertThat(declined.weeklyReflection()).isNull();
        assertThat(list(token)).isEmpty();
        assertThat(read(token).answeredAt()).isEqualTo(declined.answeredAt());
    }

    /** The reflection fails after the answer was written in the same transaction: neither stays. */
    @Test
    void shouldRollBackTheAnswerWhenTheReflectionFails() {
        String token = token(signup());

        put(token, reflection("16:00", "Mars/Olympus"))
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);

        assertThat(read(token).answeredAt()).isNull();
        assertThat(list(token)).isEmpty();
    }

    /** An account that stops being active after its sign-in: the fence refuses the save, and nothing is written. */
    @Test
    void shouldRefuseTheSaveWhenTheAccountIsNoLongerActive() {
        long account = signup();
        String token = token(account);
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", account);
        var request = new AnswerFirstAgreementRequestDTO(new ReflectionScheduleDTO(DayOfWeek.FRIDAY, "16:00", BERLIN));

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

        answer(token, reflection("16:00", BERLIN));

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

    private CheckInDTO createReflection(String token) {
        var body = new LinkedHashMap<String, Object>();
        body.put("requestId", UUID.randomUUID().toString());
        body.put("aboutGoal", false);
        body.put("weekday", DayOfWeek.MONDAY.name());
        body.put("localTime", "09:00");
        body.put("timeZone", BERLIN);
        return Objects.requireNonNull(client.post()
                .uri(CHECK_INS)
                .headers(headers -> headers.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(CheckInDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private CheckInDTO patchState(String token, CheckInDTO checkIn, String state, long revision) {
        return Objects.requireNonNull(client.patch()
                .uri(CHECK_INS + "/" + checkIn.id())
                .headers(headers -> headers.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("state", state, "revision", revision))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(CheckInDTO.class)
                .returnResult()
                .getResponseBody());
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
