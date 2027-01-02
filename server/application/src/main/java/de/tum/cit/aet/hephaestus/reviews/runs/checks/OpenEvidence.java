package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import static de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidencePiece.UNAVAILABLE;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidencePiece;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.context.evidence.ReadVersions;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckComment;
import de.tum.cit.aet.hephaestus.reviews.checks.PageReadSnapshot;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.evidence.admission.CitationVerification;
import de.tum.cit.aet.hephaestus.reviews.evidence.dto.EvidenceCitationDTO;
import de.tum.cit.aet.hephaestus.reviews.findings.CheckProofMapper;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductItemQuery;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class OpenEvidence {
    public enum Piece {
        CITATION,
        PROBLEM,
        QUESTION,
        EXAMPLE,
        HEADER,
        COMMENT
    }

    private final CurrentDeveloperLookup developer;
    private final StandingWorkspaceAccess access;
    private final CheckReaderRepository checks;
    private final CheckProofMapper proofs;
    private final EvidenceAuthorization authorization;
    private final ProductItemQuery items;
    private final CheckFreshness freshness;
    private final List<EvidenceReader> readers;
    private final JsonMapper json;
    private final CheckComment feedback;
    private final Snapshot snapshot;

    @Service
    @ConditionalOnServerRole
    static class Snapshot {
        @Transactional(
                readOnly = true,
                isolation = Isolation.REPEATABLE_READ,
                timeout = PageReadSnapshot.TIMEOUT_SECONDS)
        public <T> T read(Supplier<T> read) {
            return read.get();
        }
    }

    private record Selection(
            UUID reviewId,
            EvidenceReader owner,
            EvidenceReader.Request request,
            ReadVersions.@Nullable Evidence evidence) {}

    @Transactional(propagation = Propagation.NEVER)
    public EvidencePiece own(
            long workspaceId, UUID id, Piece piece, int index, @Nullable UUID problemId, boolean discussion) {
        return open(workspaceId, id, new Position(piece, index, problemId, discussion, null));
    }

    private record Position(
            Piece piece,
            int index,
            @Nullable UUID problemId,
            boolean discussion,
            @Nullable EvidenceCitationDTO expected) {}

    @Transactional(propagation = Propagation.NEVER)
    public EvidencePiece inline(
            long workspaceId, UUID id, Piece piece, int index, @Nullable UUID problemId, EvidenceCitationDTO expected) {
        return open(workspaceId, id, new Position(piece, index, problemId, false, expected));
    }

    private EvidencePiece open(long workspaceId, UUID id, Position position) {
        Supplier<@Nullable Selection> select = () -> select(workspaceId, id, position);
        Supplier<EvidencePiece> finish = snapshot.read(() -> {
            var selected = select.get();
            if (selected == null) return () -> UNAVAILABLE;
            if (selected.owner() instanceof EvidenceReader.Checked checked) {
                if (position.expected() != null || selected.request().citation() == null) return () -> UNAVAILABLE;
                return () -> checked.authorize(selected.request())
                        .map(read -> recheck(workspaceId, selected, select, read))
                        .orElse(UNAVAILABLE);
            }
            if (!(selected.owner() instanceof EvidenceReader.Local local)) return () -> UNAVAILABLE;
            var request = selected.request();
            var evidence = selected.evidence();
            if (position.expected() == null && evidence != null && request.citation() != null) {
                var sources = local.sources(request.citation());
                if (!request.currentSources().containsAll(sources))
                    return () -> {
                        var current = freshness.confirm(evidence, sources);
                        return recheck(workspaceId, selected, select, () -> local.read(request.withSources(current)));
                    };
            }
            var opened = local.read(request);
            if (position.piece() != Piece.COMMENT) return () -> opened;
            return () -> {
                var answer = comment(id, selected, opened);
                return recheck(workspaceId, selected, select, () -> answer);
            };
        });
        return finish.get();
    }

    private EvidencePiece recheck(
            long workspaceId, Selection selected, Supplier<@Nullable Selection> select, Supplier<EvidencePiece> read) {
        return snapshot.read(
                () -> access.isMember(workspaceId, selected.request().reader()) && selected.equals(select.get())
                        ? read.get()
                        : UNAVAILABLE);
    }

    private @Nullable Selection select(long workspaceId, UUID id, Position position) {
        var piece = position.piece();
        var index = position.index();
        var problemId = position.problemId();
        var discussion = position.discussion();
        long reader = developer.currentDeveloperIdElseThrow();
        // The rule for a check about the work needs access to its item. The evidence reader proves it for this item
        // before it answers anything.
        var check = checks.find(workspaceId, id, reader).orElse(null);
        if (check == null
                || check.getWorkspaceId() != workspaceId
                || (check.getAboutAccountId() != null && !CheckRule.isAbout(check, reader))
                || index < 0
                || (piece == Piece.PROBLEM) != (problemId != null)
                || !authorization.permits(workspaceId, check, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)) return null;
        var item = items.find(workspaceId, check.getItemId()).orElse(null);
        var version = check.getRevision();
        if (item == null
                || item.workspaceId() != workspaceId
                || item.itemId() != check.getItemId()
                || item.kind().isCapturedWork()
                || !item.kind().value().equals(check.getItemKind())
                || version == null
                || version.isBlank()
                || version.length() > 1024) return null;
        var owners = readers.stream().filter(r -> r.supports(item.kind())).toList();
        if (owners.size() != 1) return null;
        var citation = citation(check, position);
        if (citation == null && ((piece != Piece.HEADER && piece != Piece.COMMENT) || index != 0 || discussion))
            return null;
        var context = freshness.context(workspaceId, id, item);
        return new Selection(
                check.getReviewId(),
                owners.getFirst(),
                new EvidenceReader.Request(
                        item, reader, version, context.at(), context.currentSources(), citation, discussion),
                context.evidence());
    }

    private EvidencePiece comment(UUID id, Selection selected, EvidencePiece opened) {
        if (!(opened instanceof EvidencePiece.Header header)) return UNAVAILABLE;
        var request = selected.request();
        var item = request.item();
        var copy = feedback.summary(item.workspaceId(), request.reader(), selected.reviewId(), item.itemId(), id)
                .orElse(null);
        if (copy == null) return UNAVAILABLE;
        return new EvidencePiece.Comment(
                "COMMENT", header.source(), request.version(), copy.createdAt(), List.of(), copy.text(), copy.sentAt());
    }

    private EvidenceReader.@Nullable Citation citation(ReviewCheck check, Position position) {
        var index = position.index();
        if (position.piece() == Piece.HEADER || position.piece() == Piece.COMMENT) return null;
        try {
            var quotes = Objects.requireNonNull(
                    proofs.quotes(check.getWorkspaceId(), List.of(check)).get(check.getId()));
            var evidence = quotes.evidence();
            var example = quotes.example();
            EvidenceCitation c = switch (position.piece()) {
                case CITATION -> at(evidence.citations(), index);
                case QUESTION ->
                    index < evidence.openQuestions().size()
                            ? evidence.openQuestions().get(index).citation()
                            : null;
                case EXAMPLE -> example == null || index != 0 ? null : example.citation();
                case PROBLEM ->
                    at(quotes.ofProblem().getOrDefault(Objects.requireNonNull(position.problemId()), List.of()), index);
                case HEADER, COMMENT -> null;
            };
            // The reader opens the item of the check. A quote of another item, or of an item that is gone, is not
            // there.
            if (c == null || !Objects.equals(c.itemId(), check.getItemId())) return null;
            JsonNode node = json.valueToTree(c);
            if (!CitationVerification.isVerified(
                    JsonNodeFactory.instance.arrayNode().add(node))) return null;
            // The text of a quote can end between the page and this read, and the quotes after it then move up. A
            // position alone cannot prove that the opened text belongs beside the displayed quotation.
            if (position.expected() != null
                    && !position.expected().equals(json.treeToValue(node, EvidenceCitationDTO.class))) return null;
            var proof = c.verification();
            if (proof == null
                    || c.path().length() > 1024
                    || c.quote().isBlank()
                    || c.quote().length() > 4096
                    || EvidenceReader.plain(c.quote()).length() > 4096) return null;
            return new EvidenceReader.Citation(
                    c.sourceKind(),
                    c.path(),
                    c.commit(),
                    c.side(),
                    c.startLine(),
                    c.endLine(),
                    c.quote(),
                    proof.itemSha256());
        } catch (JacksonException | IllegalArgumentException malformed) {
            return null;
        }
    }

    private static @Nullable EvidenceCitation at(List<EvidenceCitation> quotes, int index) {
        return index < quotes.size() ? quotes.get(index) : null;
    }
}
