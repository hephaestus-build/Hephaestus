package de.tum.cit.aet.hephaestus.practices.practice;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.practice.dto.PracticeDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.PracticeDraftDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.PracticeProposalDTO;
import de.tum.cit.aet.hephaestus.practices.version.AppliesWhen;
import de.tum.cit.aet.hephaestus.practices.version.AppliesWhenClause;
import de.tum.cit.aet.hephaestus.practices.version.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeFiles;
import de.tum.cit.aet.hephaestus.practices.version.PracticeQuestion;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersion;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.dto.PracticeVersionDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class PracticeDraftControllerIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewAdmissionData admissions;

    @Autowired
    PracticeFiles files;

    @Autowired
    PracticeVersionService versions;

    @Autowired
    PracticeRepository practices;

    @Autowired
    PracticeVersionRepository versionRows;

    @Autowired
    WebTestClient http;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JsonMapper mapper;

    Scenario scenario;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
    }

    String root() {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug();
    }

    String token() {
        return ReviewIntegrationData.memberToken(scenario);
    }

    /** The folder of the scenario's practice, with the criteria changed so it is a definition worth trying. */
    Map<String, String> folder(String criteria) {
        return folder(criteria, null);
    }

    Map<String, String> folder(String criteria, @Nullable AppliesWhen appliesWhen) {
        var definition = versions.definitionOf(versionRows
                .findById(Objects.requireNonNull(
                        scenario.practice().getCurrentVersion().getId()))
                .orElseThrow());
        var changed = new PracticeDefinition(
                definition.name(),
                definition.reviewOn(),
                appliesWhen == null ? definition.appliesWhen() : appliesWhen,
                definition.about(),
                definition.reads(),
                definition.reviewedBy(),
                criteria,
                definition.script(),
                definition.scan(),
                definition.lineNotes(),
                definition.guidance(),
                null);
        return files.write(new CatalogPracticeDocument(new ItemKind("scm.pull_request"), null, changed));
    }

    /** Saves the folder as a client that read the practice just before. */
    PracticeDraftDTO save(String slug, Map<String, String> folder) {
        var body = new HashMap<String, Object>(Map.of("files", folder));
        practices
                .findWithDraftsByWorkspaceIdAndSlug(scenario.workspace().getId(), slug)
                .ifPresent(known -> body.put(
                        "expectedVersionId",
                        String.valueOf(known.getCurrentVersion().getId())));
        return Objects.requireNonNull(http.put()
                        .uri(root() + "/practice-drafts/" + slug)
                        .headers(h -> h.setBearerAuth(token()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(body)
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody(new ParameterizedTypeReference<List<PracticeDraftDTO>>() {})
                        .returnResult()
                        .getResponseBody())
                .getFirst();
    }

    List<String> draftSlugs() {
        return proposals().stream()
                .filter(proposal -> proposal.state() == PracticeState.DRAFT)
                .map(PracticeProposalDTO::slug)
                .toList();
    }

    @Test
    void shouldSaveAPracticeOfNearlyTheLargestSize() {
        var paths =
                IntStream.range(0, 100).mapToObj(i -> i + "/" + "p".repeat(190)).toList();
        var clause = new AppliesWhenClause(paths, null, null, null);
        var folder = folder(
                "Explain why the change is needed.",
                new AppliesWhen(Collections.nCopies(38, clause), "Not for this work."));
        assertThat(folder.values().stream().mapToInt(String::length).sum())
                .isBetween(PracticeFiles.MAX_BYTES - 40 * 1024, PracticeFiles.MAX_BYTES);

        assertThat(save("the-largest", folder).versionNumber()).isEqualTo(1);
    }

    @Test
    void shouldKeepANewDraftOutOfSelectionAndTheCatalogUntilItIsActivated() {
        var draft = save("explain-the-change", folder("Explain why the change is needed."));

        assertThat(draft.state()).isEqualTo(PracticeState.DRAFT);
        assertThat(draft.current()).isTrue();
        assertThat(draftSlugs()).containsExactly("explain-the-change");
        // The query that selection uses names the state, so it leaves the draft out.
        assertThat(practices.findByWorkspaceIdAndKind(scenario.workspace().getId(), new ItemKind("scm.pull_request")))
                .extracting(practice -> practice.getSlug())
                .doesNotContain("explain-the-change");
        http.get()
                .uri(root() + "/practices/explain-the-change")
                .headers(h -> h.setBearerAuth(token()))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        http.patch()
                .uri(root() + "/practice-drafts/explain-the-change/state")
                .headers(h -> h.setBearerAuth(token()))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("state", "ACTIVE"))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        var active = practices
                .findByWorkspaceIdAndSlug(scenario.workspace().getId(), "explain-the-change")
                .orElseThrow();
        assertThat(active.getState()).isEqualTo(PracticeState.ACTIVE);
        assertThat(active.getFeedbackMode()).isEqualTo(FeedbackMode.OFF);
        assertThat(draftSlugs()).isEmpty();
    }

    @Test
    void shouldPlaceAnActivatedDraftAfterTheOtherDraftsOfItsGroup() {
        save("explain-the-change", folder("Explain why the change is needed."));
        save("name-the-risk", folder("Name the risk of the change."));
        long workspace = scenario.workspace().getId();
        jdbc.update("UPDATE practice SET position = 9 WHERE workspace_id = ? AND slug = 'name-the-risk'", workspace);

        http.patch()
                .uri(root() + "/practice-drafts/explain-the-change/state")
                .headers(h -> h.setBearerAuth(token()))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("state", "ACTIVE"))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(practices.findByWorkspaceIdAndSlug(workspace, "explain-the-change"))
                .get()
                .extracting(Practice::getPosition)
                .isEqualTo(10);
    }

    @Test
    void shouldTryAVersionBesideAPracticeInUseWithoutChangingItsCurrentVersionOrHistory() {
        var slug = scenario.practice().getSlug();
        var currentId =
                Objects.requireNonNull(scenario.practice().getCurrentVersion().getId());

        var proposed = save(slug, folder("A stricter criterion to try first."));
        var again = save(slug, folder("A stricter criterion to try first."));

        assertThat(proposed.state()).isEqualTo(PracticeState.ACTIVE);
        assertThat(proposed.current()).isFalse();
        assertThat(again.versionId()).isEqualTo(proposed.versionId());
        assertThat(practices
                        .findByWorkspaceIdAndSlug(scenario.workspace().getId(), slug)
                        .orElseThrow()
                        .getCurrentVersion()
                        .getId())
                .isEqualTo(currentId);
        var history = http.get()
                .uri(root() + "/practices/" + slug + "/versions")
                .headers(h -> h.setBearerAuth(token()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<List<PracticeVersionDTO>>() {})
                .returnResult()
                .getResponseBody();
        assertThat(history).extracting(PracticeVersionDTO::id).doesNotContain(proposed.versionId());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{name}", "{reviewedBy,by}"})
    void shouldListAVersionThatThisReleaseCannotReadAndRefuseToEditIt(String missing) {
        var slug = scenario.practice().getSlug();
        var current = String.valueOf(scenario.practice().getCurrentVersion().getId());
        var old = String.valueOf(jdbc.queryForObject(
                """
                INSERT INTO practice_version(workspace_id, practice_id, number, definition, identity_key, comparability_class)
                SELECT workspace_id, practice_id, 9, definition #- CAST(? AS text[]), identity_key, comparability_class
                FROM practice_version WHERE workspace_id = ? AND id = ? RETURNING id
                """,
                Long.class,
                missing,
                scenario.workspace().getId(),
                scenario.practice().getCurrentVersion().getId()));

        var history = http.get()
                .uri(root() + "/practices/" + slug + "/versions")
                .headers(h -> h.setBearerAuth(token()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<List<PracticeVersionDTO>>() {})
                .returnResult()
                .getResponseBody();
        assertThat(history).extracting(PracticeVersionDTO::id).containsExactlyInAnyOrder(old, current);
        assertThat(history)
                .filteredOn(version -> version.id().equals(old))
                .singleElement()
                .satisfies(version -> {
                    assertThat(version.definition()).isNull();
                    assertThat(Objects.requireNonNull(version.status()).blockedReason())
                            .contains("cannot check work with this version");
                });

        http.put()
                .uri(root() + "/practice-drafts/" + slug)
                .headers(h -> h.setBearerAuth(token()))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("instructions", "Name the risk.", "baseVersionId", old, "expectedVersionId", current))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("Hephaestus cannot read this version any more. Start the change from the current version.");
        assertThat(proposals()).isEmpty();
    }

    @Test
    void shouldShowOnlyThisWorkspacesProposalsAndRefuseToActivateAReplacementDraft() {
        var draft = save("explain-the-change", folder("Explain why the change is needed."));
        var proposed = save(scenario.practice().getSlug(), folder("Explain the risk."));
        var other = data.scenario();
        http.get()
                .uri("/workspaces/" + other.workspace().getWorkspaceSlug() + "/practice-drafts/proposals")
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(other)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .json("[]");

        http.get()
                .uri(root() + "/practice-drafts/proposals")
                .headers(h -> h.setBearerAuth(token()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[*].versionId")
                .value(ids -> assertThat(ids.toString()).contains(draft.versionId(), proposed.versionId()))
                .jsonPath("$[*].trialState")
                .isEqualTo(List.of("NOT_TRIED", "NOT_TRIED"));
        save(draft.slug(), folder("Describe the alternative."));
        http.patch()
                .uri(root() + "/practice-drafts/" + draft.slug() + "/state")
                .headers(h -> h.setBearerAuth(token()))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("state", "ACTIVE", "expectedVersionId", draft.versionId()))
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);
        assertThat(draftSlugs()).containsExactly(draft.slug());
    }

    @Test
    void shouldDismissAProposalForEveryAdminUntilItsDefinitionIsSavedAgain() {
        var slug = scenario.practice().getSlug();
        var currentId =
                Objects.requireNonNull(scenario.practice().getCurrentVersion().getId());
        String before = practiceTag();
        var proposed = save(slug, folder("Explain the risk."));
        assertThat(practiceTag()).isNotEqualTo(before);
        var kept = save(slug, folder("Explain the alternative."));
        assertThat(proposalIds()).containsExactlyInAnyOrder(proposed.versionId(), kept.versionId());

        String waiting = practiceTag();
        assertThat(dismiss(proposed.versionId())).isEqualTo(204);
        String dismissed = practiceTag();
        assertThat(dismissed).isNotEqualTo(waiting);

        assertThat(proposalIds()).containsExactly(kept.versionId());
        var stored = versionRows.findById(Long.parseLong(proposed.versionId())).orElseThrow();
        assertThat(stored.getDismissedAt()).isNotNull();
        assertThat(practices
                        .findByWorkspaceIdAndSlug(scenario.workspace().getId(), slug)
                        .orElseThrow()
                        .getCurrentVersion()
                        .getId())
                .isEqualTo(currentId);
        assertThat(dismissalRows()).isEqualTo(1);

        // A second click on a page that is out of date changes nothing and leaves no second row.
        assertThat(dismiss(proposed.versionId())).isEqualTo(204);
        assertThat(dismissalRows()).isEqualTo(1);

        assertThat(save(slug, folder("Explain the risk.")).versionId()).isEqualTo(proposed.versionId());
        assertThat(practiceTag()).isNotIn(dismissed, waiting);
        assertThat(proposalIds()).containsExactlyInAnyOrder(proposed.versionId(), kept.versionId());
    }

    /** An earlier release stored a proposal with another accepted pin than the one that publishing it now saves. */
    @Test
    void shouldFindAndCloseAProposalThatWasStoredWithAnotherAcceptedPin() {
        var practice = scenario.practice();
        var slug = practice.getSlug();
        var criteria = "Explain the risk.";
        var current = versions.definitionOf(practice.getCurrentVersion());
        var proposed = DefinitionTestFixtures.withCriteria(current, criteria);
        var otherPin = DefinitionTestFixtures.onPredecessorContract(proposed);
        assertThat(otherPin).isNotEqualTo(proposed);
        var stored = versionRows.saveAndFlush(new PracticeVersion(
                practice,
                2,
                mapper.valueToTree(otherPin),
                null,
                true,
                Objects.requireNonNull(practice.getCurrentVersion().getIdentityKey()),
                Objects.requireNonNull(practice.getCurrentVersion().getComparabilityClass())));
        var storedId = Objects.requireNonNull(stored.getId()).toString();
        assertThat(proposalIds()).containsExactly(storedId);

        assertThat(save(slug, folder(criteria)).versionId()).isEqualTo(storedId);

        var published = versions.append(practice, otherPin, null);
        assertThat(versions.definitionOf(published)).isEqualTo(proposed);
        assertThat(proposalIds()).isEmpty();
    }

    /** Publishing the proposal still saves a version, so the list keeps it until then. */
    @Test
    void shouldListAProposalWhenTheCurrentVersionStoresAQuestionWithSpaceAroundIt() {
        var practice = scenario.practice();
        var definition = DefinitionTestFixtures.withQuestions(
                versions.definitionOf(practice.getCurrentVersion()),
                List.of(new PracticeQuestion("names-change", "Does the description name the change?")));
        ObjectNode spaced = mapper.valueToTree(definition);
        ((ObjectNode) spaced.path("questions").get(0)).put("text", " Does the description name the change? ");
        practice.setCurrentVersion(versionRows.saveAndFlush(new PracticeVersion(
                practice,
                2,
                spaced,
                null,
                false,
                Objects.requireNonNull(practice.getCurrentVersion().getIdentityKey()),
                Objects.requireNonNull(practice.getCurrentVersion().getComparabilityClass()))));
        practices.saveAndFlush(practice);

        var proposed = versions.propose(practice, definition, null);

        assertThat(proposalIds())
                .containsExactly(Objects.requireNonNull(proposed.getId()).toString());
    }

    /** A stopped practice is in use, so its proposals follow the same rules: another accepted pin alone is none. */
    @Test
    void shouldListAndDismissTheProposalsOfAStoppedPractice() {
        var practice = scenario.practice();
        var current = versions.definitionOf(practice.getCurrentVersion());
        var otherPin = DefinitionTestFixtures.onPredecessorContract(current);
        assertThat(otherPin).isNotEqualTo(current);
        versionRows.saveAndFlush(new PracticeVersion(
                practice,
                2,
                mapper.valueToTree(otherPin),
                null,
                true,
                Objects.requireNonNull(practice.getCurrentVersion().getIdentityKey()),
                Objects.requireNonNull(practice.getCurrentVersion().getComparabilityClass())));
        var proposed = save(practice.getSlug(), folder("Explain the risk."));

        jdbc.update("UPDATE practice SET state = 'STOPPED', stopped_at = now() WHERE id = ?", practice.getId());

        assertThat(proposalIds()).containsExactly(proposed.versionId());
        assertThat(dismiss(proposed.versionId())).isEqualTo(204);
        assertThat(proposalIds()).isEmpty();
    }

    @Test
    void shouldRefuseToDismissAVersionThatIsNoProposalOfThisWorkspace() {
        var current =
                Objects.requireNonNull(scenario.practice().getCurrentVersion().getId());
        var draft = save("explain-the-change", folder("Explain why the change is needed."));
        var own = scenario;
        scenario = data.scenario();
        var foreign = save(scenario.practice().getSlug(), folder("Explain the risk."));
        var other = scenario;
        scenario = own;

        assertThat(dismiss(current.toString())).isEqualTo(400);
        assertThat(dismiss(draft.versionId())).isEqualTo(400);
        assertThat(dismiss(foreign.versionId())).isEqualTo(404);

        assertThat(proposalIds()).containsExactly(draft.versionId());
        assertThat(dismissalRows()).isZero();
        scenario = other;
        assertThat(proposalIds()).containsExactly(foreign.versionId());
    }

    List<PracticeProposalDTO> proposals() {
        return Objects.requireNonNull(http.get()
                .uri(root() + "/practice-drafts/proposals")
                .headers(h -> h.setBearerAuth(token()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<List<PracticeProposalDTO>>() {})
                .returnResult()
                .getResponseBody());
    }

    List<String> proposalIds() {
        return proposals().stream().map(PracticeProposalDTO::versionId).toList();
    }

    int dismiss(String versionId) {
        return http.delete()
                .uri(root() + "/practice-drafts/proposals/" + versionId)
                .headers(h -> h.setBearerAuth(token()))
                .exchange()
                .expectBody(Void.class)
                .returnResult()
                .getStatus()
                .value();
    }

    long dismissalRows() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM config_audit_event WHERE workspace_id = ? AND entity_type = 'PRACTICE_DEFINITION'"
                        + " AND 'dismissed' = ANY(changed_keys)",
                Long.class,
                scenario.workspace().getId()));
    }

    private String practiceTag() {
        return Objects.requireNonNull(http.get()
                        .uri(root() + "/practices/" + scenario.practice().getSlug())
                        .headers(h -> h.setBearerAuth(token()))
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody(PracticeDTO.class)
                        .returnResult()
                        .getResponseBody())
                .etag();
    }

    @Test
    void shouldCompareAfterAConcurrentSaveCommits(
            @Autowired PracticeDraftService drafts, @Autowired TransactionTemplate transactions) throws Exception {
        String tag = practiceTag();
        String slug = scenario.practice().getSlug();
        var ctx = WorkspaceContext.fromWorkspace(scenario.workspace(), null, null);
        var folder = folder("Explain the risk of the change.");
        var holder = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> drafts.save(
                        ctx,
                        slug,
                        folder,
                        scenario.practice().getCurrentVersion().getId()));
        var deletion = CompletableFuture.runAsync(() -> http.delete()
                .uri(root() + "/practices/" + slug)
                .header("If-Match", tag)
                .headers(h -> h.setBearerAuth(token()))
                .exchange()
                .expectStatus()
                .isEqualTo(412)
                .expectBody(Void.class));
        holder.commitAfter(deletion, () -> assertThat(deletion).isNotDone());
        deletion.get(25, TimeUnit.SECONDS);
        assertThat(proposals()).extracting(PracticeProposalDTO::slug).containsExactly(slug);
    }

    @Test
    void shouldKeepAPracticeInUseWithARunningTrial() {
        String tag = practiceTag();
        var trial = admissions.pending(
                scenario, Instant.now(), null, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL);
        assertThat(practiceTag()).isEqualTo(tag);
        http.delete()
                .uri(root() + "/practices/" + scenario.practice().getSlug())
                .headers(h -> h.setBearerAuth(token()))
                .header("If-Match", tag)
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.PRACTICE_HAS_REVIEW_HISTORY.uri().toString());
        assertThat(practiceTag()).isEqualTo(tag);
        assertThat(trialStatus(trial.review().getId())).isEqualTo("RUNNING");
    }

    private String trialStatus(UUID id) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT status FROM review WHERE workspace_id = ? AND id = ?",
                String.class,
                scenario.workspace().getId(),
                id));
    }

    private void refuseDraftDelete(String uri, String tag) {
        http.delete()
                .uri(uri)
                .headers(h -> h.setBearerAuth(token()))
                .header("If-Match", tag)
                .exchange()
                .expectStatus()
                .isEqualTo(412)
                .expectBody(Void.class);
    }

    @Test
    void shouldDeleteADraftWithItsTrials() {
        var draft = save("explain-the-change", folder("Explain why the change is needed."));
        var practice = draft(draft.slug());
        var trial = admissions.pending(
                new Scenario(
                        scenario.workspace(), data.member(scenario.workspace().getId()), practice, scenario.item()),
                Instant.now(),
                null,
                "item-version-" + UUID.randomUUID(),
                ReviewOrigin.TRIAL);

        String uri = root() + "/practice-drafts/explain-the-change";
        http.delete()
                .uri(uri)
                .headers(h -> h.setBearerAuth(token()))
                .exchange()
                .expectStatus()
                .isEqualTo(428)
                .expectBody(Void.class);
        refuseDraftDelete(uri, draft.etag());
        assertThat(trialStatus(trial.review().getId())).isEqualTo("RUNNING");
        String running = proposals().getFirst().etag();
        var changed = save(draft.slug(), folder("Explain why the change matters."));
        refuseDraftDelete(uri, running);
        assertThat(proposals().getFirst().etag()).isEqualTo(changed.etag());

        // The trial belongs to another requester and an earlier version of this draft.
        jdbc.update(
                "UPDATE review SET status='CANCELLED', stop_reason='CANCELLED', completed_at=now() WHERE workspace_id=? AND id=?",
                scenario.workspace().getId(),
                trial.review().getId());
        refuseDraftDelete(uri, changed.etag());
        assertThat(trialStatus(trial.review().getId())).isEqualTo("CANCELLED");
        String tag = proposals().getFirst().etag();
        http.delete()
                .uri(uri)
                .headers(h -> h.setBearerAuth(token()))
                .header("If-Match", tag)
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        http.delete()
                .uri(uri)
                .headers(h -> h.setBearerAuth(token()))
                .header("If-Match", tag)
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM review WHERE id = ?",
                        Long.class,
                        trial.review().getId()))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM practice WHERE id = ?", Long.class, practice.getId()))
                .isZero();
    }

    @Test
    void shouldListATrialOfADraftAmongTheReviews() {
        var draft = save("explain-the-change", folder("Explain why the change is needed."));
        var practice = draft(draft.slug());
        var trial = admissions.pending(
                new Scenario(scenario.workspace(), scenario.account(), practice, scenario.item()),
                Instant.now(),
                null,
                "item-version-" + UUID.randomUUID(),
                ReviewOrigin.TRIAL);

        http.get()
                .uri(root() + "/practices/reviews")
                .headers(h -> h.setBearerAuth(token()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].id")
                .isEqualTo(trial.review().getId().toString())
                .jsonPath("$.content[0].practices[0].practiceSlug")
                .isEqualTo(draft.slug())
                .jsonPath("$.content[0].practices[0].practiceName")
                .isEqualTo(draft.name())
                .jsonPath("$.content[0].practices[0].practiceVersionId")
                .isEqualTo(draft.versionId());
    }

    @Test
    void shouldKeepTheVersionInEffectWhenAVersionIsTriedBesideIt() {
        var slug = scenario.practice().getSlug();
        var currentId =
                Objects.requireNonNull(scenario.practice().getCurrentVersion().getId());
        save(slug, folder("A stricter criterion to try first."));

        assertThat(versionRows.findAt(
                        scenario.workspace().getId(),
                        List.of(scenario.practice().getId()),
                        Instant.now()))
                .extracting(v -> v.id())
                .containsExactly(currentId);
    }

    @Test
    void shouldRefuseToDeleteAPracticeInUseAsADraft() {
        http.delete()
                .uri(root() + "/practice-drafts/" + scenario.practice().getSlug())
                .header("If-Match", practiceTag())
                .headers(h -> h.setBearerAuth(token()))
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.PRACTICE_NOT_A_DRAFT.uri().toString());
    }

    @Test
    void shouldRefuseAnInvalidFolderWithItsProblemsAndSaveNothing() {
        http.put()
                .uri(root() + "/practice-drafts/broken")
                .headers(h -> h.setBearerAuth(token()))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("files", Map.of("practice.md", "no front matter")))
                .exchange()
                .expectStatus()
                .isEqualTo(422)
                .expectBody()
                .jsonPath("$.problems[0].file")
                .isEqualTo("practice.md");
        assertThat(draftSlugs()).isEmpty();
    }

    /** Reads a draft practice by its id, which no state filter hides. */
    private Practice draft(String slug) {
        Long id = jdbc.queryForObject(
                "SELECT id FROM practice WHERE workspace_id = ? AND slug = ?",
                Long.class,
                scenario.workspace().getId(),
                slug);
        return practices.findById(Objects.requireNonNull(id)).orElseThrow();
    }
}
