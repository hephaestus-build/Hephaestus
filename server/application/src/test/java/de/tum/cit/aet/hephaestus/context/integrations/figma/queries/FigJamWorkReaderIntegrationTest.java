package de.tum.cit.aet.hephaestus.context.integrations.figma.queries;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FigJamSectionDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceActivityReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOccurrenceDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkActivityReader.History;
import de.tum.cit.aet.hephaestus.context.queries.AdmittedWorkDetailDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.runtime.time.TimeRange;
import de.tum.cit.aet.hephaestus.reviews.review.BoardStorageData;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.reactive.server.WebTestClient;

class FigJamWorkReaderIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final ProviderReference.Origin ORIGIN = ProviderReference.Origin.submission(IntegrationKind.FIGMA);
    private static final TimeRange ALL = new TimeRange(Instant.EPOCH, Instant.parse("2100-01-01T00:00:00Z"));

    @Autowired
    private FigJamWorkReader reader;

    @Autowired
    private BoardStorageData boards;

    @Autowired
    private SqlReadMeasurement reads;

    @Autowired
    private QueryPlans plans;

    @Autowired
    private WebTestClient http;

    @Autowired
    private JwtDecoder decoder;

    private Workspace workspace;
    private long ws;
    private long mine;
    private long theirs;

    @BeforeEach
    void signIn() {
        var sender = persistUser("testuser");
        workspace = createWorkspace("board-history", "Board history", "board-history", AccountType.ORG, sender);
        ws = workspace.getId();
        mine = accountId(sender);
        var peer = persistUser("mentor");
        ensureMembership(workspace, peer, Membership.WorkspaceRole.MEMBER);
        theirs = accountId(peer);
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(decoder.decode("mock-jwt-member-" + mine)));
    }

    @AfterEach
    void clearPrincipal() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldKnowTheHistoryOnlyAsLongAsSubmissionsAreKept() {
        var limit = Instant.now().atZone(ZoneOffset.UTC).minusMonths(24);
        assertThat(reader.historySince(ws, mine, limit.plusDays(1).toInstant())).isEqualTo(History.COMPLETE);
        assertThat(reader.historySince(ws, mine, limit.minusDays(1).toInstant()))
                .isEqualTo(History.PARTIAL);
    }

    @Test
    void shouldShowOnlyTheReadersSubmissionsWhenTwoMembersSendOneBoard() {
        long board = BoardRows.board(ws);
        long item = boards.item(workspace, board);
        var other = boards.version(workspace, board, theirs, "Peer only");
        assertThat(reader.forMember(ws, mine)).isEmpty();
        var retired = boards.version(workspace, board, mine, "Expired");
        boards.expire(retired);
        var older = boards.version(workspace, board, mine, "First sketch");
        var selected = boards.versionOf(workspace, board, mine, """
                {"normalizer":"figma-selection/1","elements":[
                  {"id":"1:1","kind":"section","parent":null,"name":"Arrival"},
                  {"id":"1:2","kind":"sticky","parent":"1:1","text":"Pick a project","displayedAuthor":"Ada","color":"#FF8800","bounds":{"x":4,"y":1,"width":72,"height":40}},
                  {"id":"1:3","kind":"section","parent":"1:1","name":"Samples"},
                  {"id":"1:4","kind":"sticky","parent":"1:3","text":"Show an example"},
                  {"id":"1:5","kind":"sticky","parent":null,"text":"Skip the tour"}
                ],"limitations":[]}
                """);
        boards.version(workspace, board, theirs, "Peer update");
        var query = new SourceActivityReader.Query(ws, mine, ALL, false, null, null, 10);
        assertThat(reader.forMember(ws, mine)).containsExactly(ORIGIN);
        assertThat(reader.forMember(ws, theirs)).isEmpty();
        var activity = reader.activity(query);
        assertThat(activity).hasSize(1);
        var entry = activity.getFirst();
        assertThat(entry.item().itemId()).isEqualTo(item);
        assertThat(entry.author()).isNull();
        assertThat(entry.counts()).containsOnlyKeys("SUBMITTED").containsEntry("SUBMITTED", 2);
        assertThat(Objects.requireNonNull(entry.facts()).stickyCount()).isEqualTo(3);
        assertThat(reader.activity(new SourceActivityReader.Query(
                        ws,
                        mine,
                        ALL,
                        false,
                        null,
                        null,
                        10,
                        true,
                        new SourceActivityReader.Team(Set.of(theirs), Set.of()))))
                .isEmpty();
        var events = entry.occurrences();
        var actor = Objects.requireNonNull(events.getFirst().actor());
        assertThat(actor.id()).isEqualTo(Long.toString(mine));
        assertThat(actor.origin()).isEqualTo(ORIGIN);
        var range =
                new TimeRange(events.getLast().occurredAt(), events.getFirst().occurredAt());
        var earlier = reader.activity(
                        new SourceActivityReader.Query(ws, mine, range, true, ORIGIN.sourceKey(), null, 1))
                .getFirst();
        assertThat(earlier.occurrences()).containsExactly(events.getLast());
        assertThat(earlier.expectedRevision()).isEqualTo(selected.toString());
        assertThat(reader.activity(new SourceActivityReader.Query(ws, mine, ALL, false, "unknown", null, 10)))
                .isEmpty();

        var response = http.get()
                .uri("/workspaces/board-history/work/items/" + item)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(AdmittedWorkDetailDTO.class)
                .returnResult();
        http.get()
                .uri("/workspaces/board-history/work/items/" + item + "/history")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(events.size());
        var reference =
                Objects.requireNonNull(response.getResponseBody()).item().reference();
        var detail = reader.detail(entry.item(), mine, reference, selected.toString())
                .orElseThrow();
        assertThat(detail.history()).containsExactlyElementsOf(events);
        var figma = Objects.requireNonNull(detail.figma());
        assertThat(figma.submittedBy()).isEqualTo(actor);
        assertThat(figma.submittedAt()).isEqualTo(events.getFirst().occurredAt());
        assertThat(figma.sections()).extracting(FigJamSectionDTO::title).containsExactly("Arrival", "Samples", null);
        assertThat(figma.sections())
                .extracting(FigJamSectionDTO::notes)
                .containsExactly(List.of("Pick a project"), List.of("Show an example"), List.of("Skip the tour"));
        assertThat(figma.sections().getFirst().elements())
                .containsExactly(new FigJamSectionDTO.Element(
                        "1:2",
                        "sticky",
                        "Pick a project",
                        "Ada",
                        "#FF8800",
                        new FigJamSectionDTO.Bounds(4, 1, 72, 40)));
        assertThat(figma.sections().getLast().elements().getFirst().authorName())
                .isNull();
        assertThat(reader.detail(entry.item(), mine, reference, other.toString()))
                .isEmpty();
        assertThat(reader.detail(entry.item(), mine, reference, retired.toString()))
                .isEmpty();
        assertThat(reader.detail(entry.item(), theirs, reference, other.toString()))
                .isEmpty();
        boards.expire(selected);
        assertThat(reader.detail(entry.item(), mine, reference, selected.toString()))
                .isEmpty();
        boards.expire(older);
        assertThat(reader.forMember(ws, mine)).isEmpty();
        assertThat(reader.activity(query)).isEmpty();
    }

    @Test
    void shouldPageWholeBoardsAtConstantCostWhenOneHasMoreThanTwentyVersions() {
        long board = BoardRows.board(ws);
        long first = boards.item(workspace, board);
        boards.version(workspace, board, mine);
        var query = new SourceActivityReader.Query(ws, mine, ALL, true, null, null, 10);
        var one = reads.measure(() -> reader.activity(query));
        assertThat(one.value()).hasSize(1);
        long secondBoard = BoardRows.board(ws);
        long second = boards.item(workspace, secondBoard);
        boards.version(workspace, secondBoard, mine);
        for (int i = 0; i < 21; i++) boards.version(workspace, board, mine, "Draft " + i);
        var many = reads.measure(() -> reader.activity(query));
        assertThat(many.cost().statements()).isEqualTo(one.cost().statements());
        assertThat(plans.fullScans(many.sql())).isEmpty();
        assertThat(many.value()).extracting(row -> row.item().itemId()).containsExactly(first, second);
        var page = reader.activity(new SourceActivityReader.Query(ws, mine, ALL, false, null, null, 1));
        assertThat(page).containsExactly(many.value().getFirst());
        var latest = page.getFirst();
        var daily = reader.activity(new SourceActivityReader.Query(ws, mine, ALL, false, null, null, 1, true))
                .getFirst();
        assertThat(daily.dailyCounts().values().stream()
                        .mapToInt(Integer::intValue)
                        .sum())
                .isEqualTo(22);
        assertThat(latest.counts()).containsEntry("SUBMITTED", 22);
        assertThat(latest.occurrences())
                .hasSize(20)
                .extracting(SourceOccurrenceDTO::occurredAt)
                .isSortedAccordingTo(Comparator.reverseOrder());
        var before = new SourceActivityReader.Position(
                latest.occurrences().getFirst().occurredAt(), first);
        assertThat(reader.activity(new SourceActivityReader.Query(ws, mine, ALL, false, null, before, 10)))
                .containsExactly(many.value().getLast());
    }
}
