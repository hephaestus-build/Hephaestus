package de.tum.cit.aet.hephaestus.reviews.checks;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationObservations;
import de.tum.cit.aet.hephaestus.reviews.checks.OwnChecksRepository.Quoted;
import de.tum.cit.aet.hephaestus.reviews.checks.OwnChecksRepository.Row;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingWords;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Conclusion;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
class OwnChecksService implements OwnChecks {
    private final OwnChecksRepository rows;
    private final CriterionAnswersRepository answers;
    private final FindingWords words;
    private final CheckReaders readers;
    private final QuotesInText quotes;
    private final ProductItemQuery items;
    private final RegisteredItemLabels labels;
    private final ObjectProvider<EvaluationObservations> evaluation;

    /** @param open the work of the rows that the person can open now */
    private record Read(List<Row> rows, Set<Long> open) {}

    /** @param item whose words these are */
    private record Shown(long item, Quote quote) {}

    private record One(Row row, boolean open, List<Said> findings, List<Shown> quotes) {}

    @Override
    public Newest newest(long workspaceId, long accountId, Instant since, int limit) {
        if (limit < 1 || limit > MAX) throw new IllegalArgumentException("The limit is from 1 to " + MAX);
        var read = readers.withQuotes(workspaceId, accountId, access -> {
            var found = rows.newest(workspaceId, accountId, since, limit + 1);
            return new Read(
                    found, found.stream().map(Row::item).filter(access::mayOpen).collect(Collectors.toSet()));
        });
        var shown = read.rows().stream().limit(limit).toList();
        var readable =
                items.readableByAi(workspaceId, shown.stream().map(Row::item).collect(Collectors.toSet()));
        var work = work(workspaceId, read.open());
        var checks = shown.stream()
                .filter(row -> readable.contains(row.item()))
                .map(row -> check(workspaceId, row, work.get(row.item())))
                .toList();
        return new Newest(checks, shown.size() - checks.size(), read.rows().size() > limit);
    }

    @Override
    public Optional<Opened> one(long workspaceId, long accountId, UUID checkId) {
        return read(workspaceId, accountId, checkId).map(one -> opened(workspaceId, one, one.quotes()));
    }

    @Override
    public Optional<Opened> oneForConversation(long workspaceId, long accountId, UUID checkId) {
        return read(workspaceId, accountId, checkId).flatMap(one -> {
            var used = one.quotes().stream().map(Shown::item).collect(Collectors.toSet());
            used.add(one.row().item());
            var readable = items.readableByAi(workspaceId, used);
            if (!readable.contains(one.row().item())) return Optional.empty();
            return Optional.of(opened(
                    workspaceId,
                    one,
                    one.quotes().stream()
                            .filter(quote -> readable.contains(quote.item()))
                            .toList()));
        });
    }

    private Optional<One> read(long workspaceId, long accountId, UUID checkId) {
        return readers.withQuotes(
                workspaceId,
                accountId,
                access -> rows.one(workspaceId, accountId, checkId).stream()
                        .findFirst()
                        .map(row -> new One(
                                row,
                                access.mayOpen(row.item()),
                                findings(workspaceId, checkId, access),
                                rows.quotes(workspaceId, checkId).stream()
                                        .filter(quote -> access.mayQuote(quote.item(), quote.connection()))
                                        .map(OwnChecksService::shown)
                                        .distinct()
                                        .toList())));
    }

    private static Shown shown(Quoted quote) {
        return new Shown(
                Objects.requireNonNull(quote.item()),
                new Quote(
                        quote.partType(),
                        quote.partKey(),
                        quote.from(),
                        quote.to(),
                        CredentialForm.withoutValues(quote.words())));
    }

    private Opened opened(long workspaceId, One one, List<Shown> quotes) {
        var row = one.row();
        var work = one.open() ? work(workspaceId, Set.of(row.item())).get(row.item()) : null;
        return new Opened(
                check(workspaceId, row, work),
                one.open() && changed(workspaceId, row),
                one.findings(),
                quotes.stream().map(Shown::quote).toList());
    }

    private List<Said> findings(long workspace, UUID check, QuoteAccess access) {
        var explaining = answers.conclusions(workspace, List.of(check)).getOrDefault(check, List.of());
        var said =
                words.of(workspace, explaining.stream().map(Conclusion::version).toList());
        var visible = quotes.ofEach(workspace, said.keySet(), access);
        return explaining.stream()
                .filter(one -> said.containsKey(one.version()))
                .map(one -> {
                    var text = Objects.requireNonNull(said.get(one.version()));
                    var shown = Objects.requireNonNull(visible.get(one.version()));
                    var explanation = text.explanation();
                    return new Said(
                            one.finding(),
                            one.version(),
                            shown.shown(text.statement()),
                            explanation == null ? null : shown.shown(explanation));
                })
                .toList();
    }

    private boolean changed(long workspace, Row row) {
        return items.find(workspace, row.item())
                .filter(item -> items.compareRevision(item, new ItemVersion(row.version(), null)) == Currentness.STALE)
                .isPresent();
    }

    /** Work that the person can open, by its number and never by its title. */
    private Map<Long, Work> work(long workspace, Collection<Long> open) {
        if (open.isEmpty()) return Map.of();
        var found = items.findAll(workspace, open);
        var named = labels.modelLabels(workspace, found.values());
        return found.entrySet().stream()
                .collect(Collectors.toMap(
                        Map.Entry::getKey,
                        item -> work(item.getKey(), item.getValue().kind().value(), named)));
    }

    private static Work work(long item, String kind, Map<Long, ItemLabel> named) {
        var label = named.get(item);
        return label == null
                ? new Work(item, kind, null, null)
                : new Work(item, label.withoutTitle().title(), label.number(), label.url());
    }

    private OwnCheck check(long workspace, Row row, @Nullable Work work) {
        evaluation.ifAvailable(
                observer -> observer.record(new EvaluationObservations.RecordRead(workspace, row.check())));
        return new OwnCheck(
                row.check(),
                row.review(),
                row.item(),
                row.question(),
                outcome(row),
                answer(row),
                row.explanation() == null ? null : CredentialForm.withoutValues(row.explanation()),
                row.at(),
                ended(row.end()),
                row.practices(),
                work);
    }

    private static Outcome outcome(Row row) {
        if (!row.status().equals("ANSWERED")) return Outcome.valueOf(row.status());
        return row.interpretation() == null ? Outcome.ANSWERED : Outcome.valueOf(row.interpretation());
    }

    private static @Nullable String answer(Row row) {
        var value = row.value();
        if (value == null) return row.label();
        var total = row.total();
        return number(value)
                + (total == null ? "" : " of " + number(total))
                + (row.unit() == null ? "" : " " + row.unit());
    }

    private static String number(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private static @Nullable Ended ended(@Nullable String stored) {
        return stored == null ? null : stored.equals("SUBJECT_CHANGED") ? Ended.WORK_CHANGED : Ended.valueOf(stored);
    }
}
