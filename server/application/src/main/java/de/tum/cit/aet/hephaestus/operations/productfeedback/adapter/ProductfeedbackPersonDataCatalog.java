package de.tum.cit.aet.hephaestus.operations.productfeedback.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.StillMatchingJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.operations.productfeedback.IssueErasure;
import de.tum.cit.aet.hephaestus.operations.productfeedback.ReportDeletion;
import de.tum.cit.aet.hephaestus.operations.productfeedback.ReportIssues;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({
    "product_feedback",
    "product_feedback_resolver",
    "product_feedback_filing",
    "product_feedback_consent",
    "product_feedback_destination",
})
public class ProductfeedbackPersonDataCatalog implements PersonDataCatalog {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final IssueErasure erasure;
    private final ReportDeletion reports;
    private final ReportIssues issues;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "product_feedback",
                        "product_feedback",
                        "t.account_id = :account",
                        "id,account_id,workspace_id,kind,message,page_path,created_at,submission_minute,app_version,resolved_at,resolved_by_account_id",
                        "id",
                        "") {
                    @Override
                    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                        return reports.selected(selection.rows().stream()
                                .map(key -> UUID.fromString(key.columns().get("id")))
                                .toList());
                    }
                },
                // Another admin can resolve the report again while the erasure runs. Then the row names that admin.
                // The same is true for the destinations.
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "product_feedback_resolver",
                        "product_feedback",
                        "t.resolved_by_account_id = :account",
                        "id,kind,resolved_at,resolved_by_account_id",
                        "id",
                        "resolved_by_account_id=NULL",
                        true),
                // The outbox has the issues of a report. Before the filings go, erasure turns these actions into
                // removals.
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "product_feedback_filing",
                        "product_feedback_filing",
                        "t.feedback_id IN (SELECT p.id FROM product_feedback p WHERE p.account_id = :account)",
                        "feedback_id,state,route,reason,allow_public,mention_login,repository,issue_title,issue_text,created_at",
                        "feedback_id",
                        "") {
                    @Override
                    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
                        var filings = super.export(selection, frozenScope);
                        var byReport = issues.exported(filings.stream()
                                .map(filing -> UUID.fromString(
                                        filing.path("feedback_id").asString()))
                                .toList());
                        for (JsonNode filing : filings)
                            ((ObjectNode) filing)
                                    .set(
                                            "issues",
                                            mapper.valueToTree(byReport.getOrDefault(
                                                    UUID.fromString(filing.path("feedback_id")
                                                            .asString()),
                                                    List.of())));
                        return filings;
                    }

                    @Override
                    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                        Long account = frozenScope.accountId();
                        if (account != null) erasure.ofAccount(account);
                        return super.erase(selection, frozenScope);
                    }
                },
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "product_feedback_consent",
                        "product_feedback_consent",
                        "t.account_id = :account",
                        "id,account_id,allow_public,mention,notice_version,created_at",
                        "id",
                        ""),
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "product_feedback_destination",
                        "product_feedback_destination",
                        "t.updated_by_account_id = :account",
                        "id,updated_at,updated_by_account_id",
                        "id",
                        "updated_by_account_id=NULL",
                        true));
    }
}
