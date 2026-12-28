package de.tum.cit.aet.hephaestus.practices.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.AcceptCatalogPracticeReleaseRequestDTO;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.CatalogGroupInputDTO;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.CatalogGroupUpdateDTO;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.CatalogPracticeDTO;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.CatalogPracticeInputDTO;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.CatalogPracticeUpdateDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.MovePracticeRequestDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.ReorderRequestDTO;
import de.tum.cit.aet.hephaestus.practices.version.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.FolderWorkflow;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinitionField;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReleaseChoice;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReviewDigest;
import de.tum.cit.aet.hephaestus.practices.version.dto.PracticeDefinitionOptionsDTO;
import de.tum.cit.aet.hephaestus.practices.version.dto.ReadSourceOptionDTO;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class CatalogAdminControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    AuthProperties authProperties;

    @Autowired
    WebTestClient client;

    @Autowired
    CatalogService catalog;

    @Autowired
    CatalogCustomizationService customization;

    @Autowired
    JsonMapper mapper;

    @Autowired
    PracticeReviewDigest digest;

    @Autowired
    CatalogEntryRepository entries;

    @Test
    @WithAdminUser
    void shouldBindAnInstancePreviewToThePackageAndLeaveWorkspaceDetailsOut() {
        persistUser("admin");
        var offer = catalog.effectiveCatalog().installablePractices().stream()
                .filter(row -> row.effective().workflow() == null
                        && row.effective().definition().scan() == null)
                .findFirst()
                .orElseThrow();
        var document = offer.effective();
        var files = DefinitionTestFixtures.workflowFiles(
                "Private check.", document.kind().value());
        var request = new CatalogPracticeUpdateDTO(
                document.kind().value(),
                document.groupSlug(),
                DefinitionTestFixtures.authoring(document.definition()),
                offer.position(),
                new FolderWorkflow("review", "names-issue", files),
                false);
        var url = "/admin/practice-catalog/practices/" + offer.slug();
        var preview = client.post()
                .uri(url + "/preview")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.eligibleWorkspaceCount")
                .isNumber()
                .jsonPath("$.packageChanges.after.key")
                .isEqualTo("review")
                .jsonPath("$.workflow.files")
                .doesNotExist()
                .jsonPath("$.workspaces")
                .doesNotExist()
                .returnResult();
        assertThat(catalog.practice(offer.slug()).effective().workflow()).isNull();
        client.put()
                .uri(url)
                .headers(TestAuthUtils.withCurrentUser())
                .header("If-Match", EntityTagPrecondition.format(offer.etag()))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isEqualTo(412)
                .expectBody(Void.class);
        client.put()
                .uri(url)
                .headers(TestAuthUtils.withCurrentUser())
                .header(
                        "If-Match",
                        Objects.requireNonNull(preview.getResponseHeaders().getETag()))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        assertThat(catalog.practice(offer.slug()).effective().workflow()).isEqualTo(request.workflow());
    }

    @Test
    @WithAdminUser
    void shouldAdvertiseNamedRegisteredApplicabilityCollections() {
        persistUser("admin");
        client.get()
                .uri("/admin/practice-catalog/definition-options")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(PracticeDefinitionOptionsDTO.class)
                .value(options -> {
                    assertThat(options.itemTypes())
                            .filteredOn(item -> item.kind().equals("scm.pull_request"))
                            .singleElement()
                            .satisfies(item -> assertThat(item.applicabilitySources())
                                    .extracting(ReadSourceOptionDTO::source, ReadSourceOptionDTO::label)
                                    .containsExactly(
                                            tuple("scm.review-threads", "Review threads"),
                                            tuple("scm.review-decision-bodies", "Review decision bodies"),
                                            tuple("scm.inline-review-comments", "Inline review comments"),
                                            tuple("scm.general-review-comments", "General review comments")));
                    assertThat(options.itemTypes())
                            .filteredOn(item -> item.kind().equals("scm.issue"))
                            .singleElement()
                            .satisfies(item -> {
                                assertThat(item.applicabilitySources()).isEmpty();
                                assertThat(item.applicabilityClauses()).isEmpty();
                            });
                });
    }

    @Test
    @WithAdminUser
    void shouldReorderCatalogGroupsWithoutChangingPracticePositions() {
        persistUser("admin");
        String suffix = UUID.randomUUID().toString();
        String first = "first-group-" + suffix;
        String second = "second-group-" + suffix;
        String practice = "ordered-practice-" + suffix;
        customization.createGroup(
                new CatalogGroupInputDTO(first, new CatalogGroupUpdateDTO("First", null, null, null, null)));
        customization.createGroup(
                new CatalogGroupInputDTO(second, new CatalogGroupUpdateDTO("Second", null, null, null, null)));
        customization.createPractice(new CatalogPracticeInputDTO(
                practice,
                new CatalogPracticeUpdateDTO(
                        "scm.pull_request",
                        first,
                        DefinitionTestFixtures.authoring(DefinitionTestFixtures.definition()),
                        7)));
        var before = catalog.effectiveCatalog();
        String tag = EntityTagPrecondition.format(before.etag());

        client.patch()
                .uri("/admin/practice-catalog/groups/reorder")
                .headers(TestAuthUtils.withCurrentUser())
                .header("If-Match", tag)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new ReorderRequestDTO(List.of(first)))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        assertThat(catalog.effectiveCatalog().etag()).isEqualTo(before.etag());
        var order = Stream.concat(
                        Stream.of(second, first),
                        before.groups().stream()
                                .map(CatalogOffer::slug)
                                .filter(slug -> !slug.equals(first) && !slug.equals(second)))
                .toList();
        client.patch()
                .uri("/admin/practice-catalog/groups/reorder")
                .headers(TestAuthUtils.withCurrentUser())
                .header("If-Match", tag)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new ReorderRequestDTO(order))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        assertThat(entries.findById(new CatalogEntry.Id(CatalogEntryType.GROUP, second))
                        .orElseThrow()
                        .getPosition())
                .isZero();
        assertThat(entries.findById(new CatalogEntry.Id(CatalogEntryType.GROUP, first))
                        .orElseThrow()
                        .getPosition())
                .isEqualTo(1);
        assertThat(entries.findById(new CatalogEntry.Id(CatalogEntryType.PRACTICE, practice))
                        .orElseThrow()
                        .getPosition())
                .isEqualTo(7);
        assertThat(catalog.practice(practice).effective().groupSlug()).isEqualTo(first);
    }

    @Test
    @WithAdminUser
    void shouldMoveACatalogPracticeThroughTheGroupRoute() {
        persistUser("admin");
        String suffix = UUID.randomUUID().toString();
        String groupSlug = "move-group-" + suffix;
        String practiceSlug = "move-practice-" + suffix;
        customization.createGroup(
                new CatalogGroupInputDTO(groupSlug, new CatalogGroupUpdateDTO("Move group", null, null, null, null)));
        customization.createPractice(new CatalogPracticeInputDTO(
                practiceSlug,
                new CatalogPracticeUpdateDTO(
                        "scm.pull_request",
                        null,
                        DefinitionTestFixtures.authoring(DefinitionTestFixtures.definition()),
                        null)));

        client.patch()
                .uri("/admin/practice-catalog/practices/{slug}/group", practiceSlug)
                .headers(TestAuthUtils.withCurrentUser())
                .header(
                        "If-Match",
                        EntityTagPrecondition.format(catalog.effectiveCatalog().etag()))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new MovePracticeRequestDTO(groupSlug, 0))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        var moved = catalog.practice(practiceSlug);
        assertThat(moved.effective().groupSlug()).isEqualTo(groupSlug);
        assertThat(moved.position()).isZero();
    }

    @Test
    @WithAdminUser
    void shouldRejectAStaleWriteWithoutDisclosingTheCurrentETag() {
        persistUser("admin");
        String slug = "stale-" + UUID.randomUUID();
        var created = customization.createPractice(new CatalogPracticeInputDTO(
                slug,
                new CatalogPracticeUpdateDTO(
                        "scm.pull_request",
                        null,
                        DefinitionTestFixtures.authoring(DefinitionTestFixtures.definition()),
                        null)));

        client.patch()
                .uri("/admin/practice-catalog/practices/{slug}/status", slug)
                .headers(TestAuthUtils.withCurrentUser())
                .header("If-Match", EntityTagPrecondition.format("stale"))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("excluded", true))
                .exchange()
                .expectStatus()
                .isEqualTo(412)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("Reload this page, then review your changes and try again.");

        var unchanged = catalog.practice(slug);
        assertThat(unchanged.excluded()).isFalse();
        assertThat(unchanged.etag()).isEqualTo(created.etag());
    }

    @Test
    @WithAdminUser
    void shouldRequireAValidInstanceCatalogDefinition() {
        persistUser("admin");
        String slug = "instance-" + UUID.randomUUID();
        var response = client.post()
                .uri("/admin/practice-catalog/practices")
                .header("Host", "workspace.example.test")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new CatalogPracticeInputDTO(
                        slug,
                        new CatalogPracticeUpdateDTO(
                                "scm.pull_request",
                                null,
                                DefinitionTestFixtures.authoring(DefinitionTestFixtures.definition()),
                                null)))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectHeader()
                .valueEquals("Location", authProperties.apiBaseUrl() + "/admin/practice-catalog/practices/" + slug)
                .expectBody()
                .jsonPath("$.kind")
                .isEqualTo("scm.pull_request")
                .jsonPath("$.definition.name")
                .isEqualTo(DefinitionTestFixtures.definition().name())
                .jsonPath("$.state")
                .isEqualTo("YOURS")
                .returnResult();
        URI location = Objects.requireNonNull(response.getResponseHeaders().getLocation());
        String applicationPath = Objects.requireNonNull(ApiPath.relative(location.getRawPath()));
        client.get()
                .uri(applicationPath)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(CatalogPracticeDTO.class)
                .value(practice -> assertThat(practice.slug()).isEqualTo(slug));
    }

    @Test
    @WithMentorUser
    void shouldRefuseInstanceCatalogWritesForAMember() {
        persistUser("mentor");
        client.post()
                .uri("/admin/practice-catalog/practices/any/preview")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new CatalogPracticeUpdateDTO(
                        "scm.pull_request",
                        null,
                        DefinitionTestFixtures.authoring(DefinitionTestFixtures.definition()),
                        null))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        client.post()
                .uri("/admin/practice-catalog/practices")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new CatalogPracticeInputDTO(
                        "unauthorized",
                        new CatalogPracticeUpdateDTO(
                                "scm.pull_request",
                                null,
                                DefinitionTestFixtures.authoring(DefinitionTestFixtures.definition()),
                                null)))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    static Stream<CatalogPracticeInputDTO> invalidPracticeInputs() {
        var definition = DefinitionTestFixtures.definition();
        return Stream.of(
                new CatalogPracticeInputDTO(
                        "scans",
                        new CatalogPracticeUpdateDTO(
                                "scm.pull_request", null, DefinitionTestFixtures.authoring(definition), null)),
                new CatalogPracticeInputDTO(
                        "Uppercase",
                        new CatalogPracticeUpdateDTO(
                                "scm.pull_request", null, DefinitionTestFixtures.authoring(definition), null)),
                new CatalogPracticeInputDTO(
                        "bad--slug",
                        new CatalogPracticeUpdateDTO(
                                "scm.pull_request", null, DefinitionTestFixtures.authoring(definition), null)),
                new CatalogPracticeInputDTO(
                        "with-a-script",
                        new CatalogPracticeUpdateDTO(
                                "scm.pull_request",
                                null,
                                DefinitionTestFixtures.authoring(
                                        DefinitionTestFixtures.withScript(definition, "export default {};")),
                                null)),
                new CatalogPracticeInputDTO(
                        "invalid-position",
                        new CatalogPracticeUpdateDTO(
                                "scm.pull_request", null, DefinitionTestFixtures.authoring(definition), -1)));
    }

    @ParameterizedTest
    @MethodSource("invalidPracticeInputs")
    @WithAdminUser
    void shouldRejectInvalidCatalogInputsBeforeWriting(CatalogPracticeInputDTO input) {
        persistUser("admin");
        client.post()
                .uri("/admin/practice-catalog/practices")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(input)
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        assertThat(entries.findById(new CatalogEntry.Id(CatalogEntryType.PRACTICE, input.slug())))
                .isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldRejectABlankGroupName() {
        persistUser("admin");
        client.post()
                .uri("/admin/practice-catalog/groups")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new CatalogGroupInputDTO(
                        "invalid-name", new CatalogGroupUpdateDTO(" ", null, null, null, null)))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
    }

    /** The proposed package replaces the script, whichever value of the script field the admin keeps. */
    @ParameterizedTest
    @EnumSource(PracticeReleaseChoice.class)
    @WithAdminUser
    void shouldRequireThePackageChoiceWhenTheCatalogReplacesAScript(PracticeReleaseChoice script) {
        persistUser("admin");
        var source = catalog.effectiveCatalog().practices().stream()
                .filter(entry -> entry.shipped() != null && entry.shipped().workflow() != null)
                .findFirst()
                .orElseThrow();
        var shipped = Objects.requireNonNull(source.shipped());
        var folder = Objects.requireNonNull(shipped.workflow());
        var old = new CatalogPracticeDocument(
                shipped.kind(),
                shipped.groupSlug(),
                DefinitionTestFixtures.withScript(shipped.definition(), "export default () => null;"));
        var row = new CatalogEntry(CatalogEntryType.PRACTICE, source.slug());
        row.setKind(shipped.kind());
        row.setDefinition(mapper.valueToTree(old.content()));
        row.setBase(mapper.valueToTree(old));
        entries.saveAndFlush(row);
        var current = catalog.practiceView(catalog.practice(source.slug()));
        assertThat(current.workflowPackage()).isNull();
        assertThat(Objects.requireNonNull(current.shippedWorkflowPackage()).key())
                .isEqualTo(folder.key());
        var url = "/admin/practice-catalog/practices/" + source.slug() + "/release";
        var tag = EntityTagPrecondition.format(current.etag());
        var choices = Map.of(PracticeDefinitionField.SCRIPT, script);
        client.put()
                .uri(url)
                .headers(TestAuthUtils.withCurrentUser())
                .header("If-Match", tag)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("choices", choices))
                .exchange()
                .expectStatus()
                .isBadRequest();
        assertThat(catalog.practice(source.slug()).effective()).isEqualTo(old);
        client.put()
                .uri(url)
                .headers(TestAuthUtils.withCurrentUser())
                .header("If-Match", tag)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new AcceptCatalogPracticeReleaseRequestDTO(choices, PracticeReleaseChoice.OFFERED))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.workflowPackage.key")
                .isEqualTo(folder.key());
        assertThat(catalog.practice(source.slug()).effective()).isEqualTo(shipped);
    }

    @Test
    @WithAdminUser
    void shouldRejectUnknownReleaseFieldsAndAcceptOneExplicitChoice() {
        persistUser("admin");
        var source = catalog.effectiveCatalog().practices().stream()
                .filter(entry -> entry.shipped() != null)
                .findFirst()
                .orElseThrow();
        var shipped = Objects.requireNonNull(source.shipped());
        var older = DefinitionTestFixtures.withCriteria(shipped.definition(), "Previously shipped criteria.");
        var row = new CatalogEntry(CatalogEntryType.PRACTICE, source.slug());
        row.setKind(shipped.kind());
        row.setDefinition(mapper.valueToTree(shipped.content()));
        row.setBase(mapper.valueToTree(new CatalogPracticeDocument(shipped.kind(), shipped.groupSlug(), older)));
        entries.saveAndFlush(row);
        var local = DefinitionTestFixtures.withCriteria(shipped.definition(), "Locally authored criteria.");
        var current = customization.updatePractice(
                source.slug(),
                new CatalogPracticeUpdateDTO(
                        source.effective().kind().value(),
                        source.effective().groupSlug(),
                        DefinitionTestFixtures.authoring(local),
                        source.position()),
                EntityTagPrecondition.parse(EntityTagPrecondition.format(
                        catalog.practice(source.slug()).etag())));
        var proposal = catalog.proposal(source.slug());
        assertThat(proposal.offeredDigest())
                .isEqualTo(digest.of(proposal.offered()))
                .isNotEqualTo(digest.of(local))
                .isNotEqualTo(proposal.etag());
        client.put()
                .uri("/admin/practice-catalog/practices/{slug}/release", source.slug())
                .headers(TestAuthUtils.withCurrentUser())
                .header("If-Match", EntityTagPrecondition.format(current.etag()))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("choices", Map.of("UNKNOWN", "OFFERED"), "workflowChoice", "OFFERED"))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        assertThat(catalog.practice(source.slug()).effective().definition()).isEqualTo(local);
        client.put()
                .uri("/admin/practice-catalog/practices/{slug}/release", source.slug())
                .headers(TestAuthUtils.withCurrentUser())
                .header("If-Match", EntityTagPrecondition.format(current.etag()))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new AcceptCatalogPracticeReleaseRequestDTO(
                        Map.of(PracticeDefinitionField.CRITERIA, PracticeReleaseChoice.OFFERED),
                        PracticeReleaseChoice.OFFERED))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.definition.criteria")
                .isEqualTo(source.effective().definition().criteria());
    }

    @Test
    @WithAdminUser
    void shouldUpdateCatalogContentUsingOnlyTheRouteSlug() {
        persistUser("admin");
        String slug = "update-" + UUID.randomUUID();
        var created = customization.createPractice(new CatalogPracticeInputDTO(
                slug,
                new CatalogPracticeUpdateDTO(
                        "scm.pull_request",
                        null,
                        DefinitionTestFixtures.authoring(DefinitionTestFixtures.definition()),
                        0)));
        var definition = DefinitionTestFixtures.rename(created.effective().definition(), "Updated through HTTP");
        client.put()
                .uri("/admin/practice-catalog/practices/{slug}", slug)
                .headers(TestAuthUtils.withCurrentUser())
                .header("If-Match", EntityTagPrecondition.format(created.etag()))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new CatalogPracticeUpdateDTO(
                        "scm.pull_request", null, DefinitionTestFixtures.authoring(definition), 0))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.slug")
                .isEqualTo(slug)
                .jsonPath("$.definition.name")
                .isEqualTo(definition.name());
        assertThat(catalog.practice(slug).effective().definition()).isEqualTo(definition);
    }

    @Test
    @WithAdminUser
    void shouldDeriveStableCodesForAuthoredReasonsAndLimitsWithoutChangingRecordedCodes() {
        persistUser("admin");
        String slug = "limit-" + UUID.randomUUID();
        var body = (ObjectNode) mapper.valueToTree(new CatalogPracticeInputDTO(
                slug,
                new CatalogPracticeUpdateDTO(
                        "scm.pull_request",
                        null,
                        DefinitionTestFixtures.authoring(DefinitionTestFixtures.definition()),
                        0)));
        var reviewedBy = (ObjectNode) body.path("definition").path("reviewedBy");
        reviewedBy.put("by", "PEOPLE");
        reviewedBy.putObject("humanReason").put("description", "The team reviews this decision together.");
        var limits = reviewedBy.putArray("limits");
        limits.addObject().put("description", "Runtime behavior was not observed.");
        limits.addObject().put("description", "Private discussions were not captured.");
        limits.addObject().put("code", "AUTHORED_LIMIT").put("description", "Keep this recorded code.");
        var first = Objects.requireNonNull(client.post()
                .uri("/admin/practice-catalog/practices")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(CatalogPracticeDTO.class)
                .returnResult()
                .getResponseBody());
        var stored = catalog.practice(slug).effective().definition().reviewedBy();
        assertThat(stored).isEqualTo(first.definition().reviewedBy());
        assertThat(Objects.requireNonNull(stored.humanReason()).description())
                .isEqualTo("The team reviews this decision together.");
        assertThat(stored.limits())
                .extracting(limit -> limit.description())
                .containsExactlyInAnyOrder(
                        "Runtime behavior was not observed.",
                        "Private discussions were not captured.",
                        "Keep this recorded code.");
        assertThat(stored.limits().stream()
                        .filter(limit -> limit.description().equals("Keep this recorded code."))
                        .findFirst()
                        .orElseThrow()
                        .code())
                .isEqualTo("AUTHORED_LIMIT");
        body.put("slug", slug + "-again");
        var repeated = Objects.requireNonNull(client.post()
                .uri("/admin/practice-catalog/practices")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(CatalogPracticeDTO.class)
                .returnResult()
                .getResponseBody());
        assertThat(repeated.definition().reviewedBy()).isEqualTo(stored);
    }
}
