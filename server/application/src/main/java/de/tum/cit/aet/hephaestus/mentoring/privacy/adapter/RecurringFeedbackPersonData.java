package de.tum.cit.aet.hephaestus.mentoring.privacy.adapter;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationAccountErasure;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContent;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.PortableField;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Section;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure.Request;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** The person whom feedback on a practice addresses gets it in their exports, and it goes with them. */
@Repository
@WorkspaceAgnostic("Export and erase the account's own feedback in every workspace")
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@ErasesColumns("recurring_feedback.account_id")
public class RecurringFeedbackPersonData
        implements PersonDataCatalog.ConversationStores,
                ConversationContent,
                ConversationAccountErasure,
                TextErasure.Store {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final Removals removals;
    private final OwnerScope owners;

    @Override
    public List<PersonDataCatalog.Store> contributors() {
        return List.of(
                new LiveJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "recurring_feedback",
                        "recurring_feedback",
                        "t.account_id = :account",
                        "id,workspace_id,criterion_id,headline,text,next_step,prepared_at,read_at,replaces_id",
                        "id,workspace_id",
                        "") {
                    @Override
                    public List<JsonNode> export(PersonDataSelection selection, PersonScope person) {
                        var rows = super.export(selection, person);
                        var held = repeatingHeldChecks(rows.stream()
                                .map(row -> UUID.fromString(row.path("id").asString()))
                                .toList());
                        for (var row : rows) {
                            if (row instanceof ObjectNode words
                                    && held.contains(
                                            UUID.fromString(row.path("id").asString())))
                                words.remove(List.of("headline", "text", "next_step"));
                        }
                        return rows;
                    }
                });
    }

    /** The feedback that rests on a check which the erasure of another person is deleting. */
    private Set<UUID> repeatingHeldChecks(List<UUID> feedback) {
        if (feedback.isEmpty()) return Set.of();
        var basis = new HashMap<UUID, Set<UUID>>();
        jdbc.query(
                "SELECT recurring_feedback_id,check_id FROM recurring_feedback_basis"
                        + " WHERE recurring_feedback_id IN (:feedback)",
                Map.of("feedback", feedback),
                row -> {
                    basis.computeIfAbsent(row.getObject(2, UUID.class), check -> new HashSet<>())
                            .add(row.getObject(1, UUID.class));
                });
        return removals.heldInSnapshot(Removals.Held.CHECK, basis.keySet()).stream()
                .flatMap(check -> Objects.requireNonNull(basis.get(check)).stream())
                .collect(Collectors.toUnmodifiableSet());
    }

    private record Row(Feedback feedback, List<UUID> checks) {}

    /** @param erasurePending the words can rest on another person's work that an erasure is deleting, so they stay out */
    public record Feedback(
            String workspace,
            @Nullable String headline,
            @Nullable String text,
            @Nullable String nextStep,
            Instant preparedAt,
            @Nullable Instant readAt,
            boolean erasurePending) {
        private Feedback withoutWords() {
            return new Feedback(workspace, null, null, null, preparedAt, readAt, true);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<Section> sections(long accountId, ObjectMapper writer) {
        var rows = jdbc.query("""
                SELECT w.slug AS workspace, f.*,
                    (SELECT string_agg(b.check_id::text,',') FROM recurring_feedback_basis b
                        WHERE b.recurring_feedback_id=f.id) AS checks
                FROM recurring_feedback f
                JOIN public.workspace_directory w ON w.id=f.workspace_id
                WHERE f.account_id=:account
                ORDER BY f.prepared_at, f.id
                """, Map.of("account", accountId), (row, _) -> {
            var read = row.getObject("read_at", OffsetDateTime.class);
            var checks = row.getString("checks");
            return new Row(
                    new Feedback(
                            row.getString("workspace"),
                            row.getString("headline"),
                            row.getString("text"),
                            row.getString("next_step"),
                            row.getObject("prepared_at", OffsetDateTime.class).toInstant(),
                            read == null ? null : read.toInstant(),
                            false),
                    checks == null
                            ? List.of()
                            : Stream.of(checks.split(",")).map(UUID::fromString).toList());
        });
        var held = removals.heldInSnapshot(
                Removals.Held.CHECK,
                rows.stream().flatMap(row -> row.checks().stream()).distinct().toList());
        return List.of(new Section(
                PortableField.RECURRING_FEEDBACK,
                writer.valueToTree(rows.stream()
                        .map(row -> row.checks().stream().anyMatch(held::contains)
                                ? row.feedback().withoutWords()
                                : row.feedback())
                        .toList())));
    }

    @Override
    @Transactional
    public void eraseAccount(long accountId) {
        jdbc.update("DELETE FROM recurring_feedback WHERE account_id=:account", Map.of("account", accountId));
    }

    @Override
    public Set<String> tables() {
        return Set.of("recurring_feedback");
    }

    /** Hephaestus wrote these words, so a person has none of their own here. */
    @Override
    public void collect(Request request, Consumer<String> words) {}

    private record Words(UUID id, String words) {}

    /** Feedback that repeats the words of the person goes whole: a gap in it would change what it says. */
    @Override
    @Transactional
    public long replace(Request request, UnaryOperator<String> redact) {
        owners.ofWorkspaceJob(request.workspaceId());
        var named = jdbc
                .query(
                        """
                        SELECT id,concat_ws(E'\\n',headline,text,next_step) AS words FROM recurring_feedback
                        WHERE workspace_id=:workspace ORDER BY id
                        """,
                        Map.of("workspace", request.workspaceId()),
                        (row, _) -> new Words(row.getObject("id", UUID.class), row.getString("words")))
                .stream()
                .filter(one -> !one.words().equals(redact.apply(one.words())))
                .map(Words::id)
                .toList();
        if (named.isEmpty()) return 0;
        return jdbc.update(
                "DELETE FROM recurring_feedback WHERE workspace_id=:workspace AND id IN (:ids)",
                Map.of("workspace", request.workspaceId(), "ids", named));
    }
}
