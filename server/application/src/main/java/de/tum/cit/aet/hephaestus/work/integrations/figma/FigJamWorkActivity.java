package de.tum.cit.aet.hephaestus.work.integrations.figma;

import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Origin;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader;
import de.tum.cit.aet.hephaestus.work.spi.WorkActivityReader;
import de.tum.cit.aet.hephaestus.work.submission.capture.SubmittedBoards;
import de.tum.cit.aet.hephaestus.work.submission.capture.SubmittedBoards.Submission;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BinaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** On which days the reader submitted which of their boards. Nobody else reads a board, so nobody else gets an event. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class FigJamWorkActivity implements WorkActivityReader {
    private final SubmittedBoards submitted;
    private final ItemIndexService items;

    @Override
    public boolean covers(IntegrationKind tool) {
        return IntegrationKind.FIGMA.equals(tool);
    }

    @Override
    public Found activity(long workspaceId, long accountId, Instant from, Instant to) {
        // The boards are read for the signed-in person. A question about somebody else has no answer here.
        if (!Objects.equals(CurrentAccount.idOrNull(), accountId)) return Found.NOTHING;
        var newest = submitted.all(PersonAct.fromPrincipal(), workspaceId).stream()
                .filter(row -> !row.submittedAt().isBefore(from) && row.submittedAt().isBefore(to))
                .collect(Collectors.toMap(
                        row -> List.of(row.itemId(), LocalDate.ofInstant(row.submittedAt(), ZoneOffset.UTC)),
                        row -> row,
                        BinaryOperator.maxBy(Comparator.comparing(Submission::submittedAt))))
                .values();
        if (newest.isEmpty()) return Found.NOTHING;
        var origin = Origin.submission(IntegrationKind.FIGMA);
        var reference = origin.person("account:" + accountId, null, null, null);
        var sender = new PlaceReader.Person(
                PlaceReader.key(IntegrationKind.FIGMA, "account", reference.id()), reference, false, accountId);
        var refs = items.findAll(
                workspaceId, newest.stream().map(Submission::itemId).distinct().toList());
        return new Found(
                newest.stream()
                        .flatMap(row -> Stream.ofNullable(refs.get(row.itemId()))
                                .map(item -> new Event(item, origin, sender, "SUBMITTED", row.submittedAt())))
                        .toList(),
                Set.of());
    }
}
