package de.tum.cit.aet.hephaestus.context.evidence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.account.people.People;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.contract.Connections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartReads;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations.Access;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations.Entry;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations.Section;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CapturedExtent;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.StoredWorkReads;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.WorkReferences;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestReviewItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.IntegrationManifest.ReviewContribution;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SnapshotIndex;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOperationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOperationManifest.Proof;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOperationManifest.Standing;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkPins;
import de.tum.cit.aet.hephaestus.context.evidence.submission.adapter.CapturedBoardDescriptor;
import de.tum.cit.aet.hephaestus.context.evidence.submission.adapter.CapturedWorkSource;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.BoardReviewGate;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.CapturedContents;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.CapturedVersionFacts;
import de.tum.cit.aet.hephaestus.context.evidence.submission.document.NumberedElement;
import de.tum.cit.aet.hephaestus.context.integrations.figma.declaration.FigmaManifest;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaFileDescriptor;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaReviewReader;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingUse;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LogCapture;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("unit")
class AdmittedSourceOperationsTest {
    private static final Instant NOW = Instant.parse("2026-12-30T00:00:00Z");
    private static final Access REVIEW = new Access(1, 7, "review", "review-id", 1, "PERSONAL");
    private static final Access RUN = new Access(1, 7, "run", "run-id", 1, "PERSONAL");
    private static final Proof PROOF = new Proof(NOW.plusSeconds(60), List.of("epoch", "selection"), List.of(8L));
    private static final ServingAnswer.Go ALLOWED = new ServingAnswer.Go(Set.of(DataHandlingTier.IN_HOUSE));
    private static final IntegrationKind TOOL = IntegrationKind.OUTLINE;
    private static final DocumentItemDescriptor DOCUMENT = new DocumentItemDescriptor();
    private static final ItemRef ITEM = new ItemRef(1, 9, DOCUMENT.kind(), 31L);
    private static final Entry PAGE = new Entry(
            "occurrence",
            "v2",
            "item/document.md",
            "  exact\ntext",
            null,
            null,
            null,
            List.of(),
            DOCUMENT.evidence().recordSource(),
            null,
            List.of());
    private static final Section TEXT = new Section("document", "complete", List.of(PAGE), List.of());

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final ItemIndexService items = mock(ItemIndexService.class);
    private final Members members = mock(Members.class);
    private final People people = mock(People.class);
    private final Connections connections = mock(Connections.class);
    private final ItemReaders readers = mock(ItemReaders.class);
    private final SourceOperationManifest manifest = mock(SourceOperationManifest.class);
    private final SourceOperationManifest.Reader reader = mock(SourceOperationManifest.Reader.class);

    private interface CheckedSource extends WorkPins, ItemSourceAccess {}

    private final CheckedSource source = mock(CheckedSource.class);

    @Test
    void shouldBindAutomaticReviewsToTheItemAndRecheckItsProjectionForEveryReader() {
        var operations = documents();
        var owner = new Access(1, 0, "review", "review-id", 1, "PERSONAL");
        var run = new Access(1, 0, "run", "run-id", 1, "PERSONAL");
        var kind = ITEM.kind().value();
        var address = Address.item(kind, "9").at("v2");
        PartReads<?> shared = mock(PartReads.class);
        PartReads<?> person = mock(PartReads.class);
        when(readers.review(1, 31, kind, "9", "v2")).thenReturn(new ItemReaders.Destination(shared, address));
        when(shared.visibility(address)).thenReturn(Optional.of("selected"));
        when(readers.bind(1, 31, 7, ItemReaders.Purpose.VIEW)).thenReturn(person);
        when(person.visibility(address)).thenReturn(Optional.of("selected"));
        var snapshot = operations.capture(owner, "9", "v2").orElseThrow();
        assertThat(snapshot.sections()).isEmpty();
        assertThat(snapshot.accounts()).isEmpty();
        var keys = snapshot.dependencies();
        assertThat(operations.permits(run, "9", "v2", keys)).isTrue();
        assertThat(operations.permitsReader(run, 7, "9", "v2", keys)).isTrue();
        when(person.visibility(address)).thenReturn(Optional.of("different"));
        assertThat(operations.permitsReader(run, 7, "9", "v2", keys)).isFalse();
        when(shared.visibility(address)).thenReturn(Optional.of("different"));
        assertThat(operations.permits(run, "9", "v2", keys)).isFalse();
        when(shared.visibility(address)).thenReturn(Optional.empty());
        assertThat(operations.capture(owner, "9", "v2")).isEmpty();
        assertThat(operations.permits(run, "9", "v2", keys)).isFalse();
        verifyNoInteractions(reader);
    }

    @Test
    void distinguishesConnectedFilesFromSubmittedBoardsInTheSameIntegration() {
        var figma = new FigmaManifest();
        var file = new FigmaFileDescriptor();
        var board = new CapturedBoardDescriptor();
        when(manifest.kind()).thenReturn(figma.kind());
        when(manifest.submittedKinds()).thenReturn(figma.submittedKinds());
        when(manifest.reviewContribution()).thenReturn(figma.reviewContribution());
        when(manifest.reader(any())).thenReturn(Optional.of(reader));
        var purpose = SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW;
        assertThat(SourceOperation.declare(manifest, file, false, purpose)).isPresent();
        assertThat(SourceOperation.declare(manifest, board, true, purpose)).isPresent();
        assertThat(SourceOperation.declare(manifest, file, true, purpose)).isEmpty();
        assertThat(SourceOperation.declare(manifest, board, false, purpose)).isEmpty();
    }

    @Test
    void shouldReadOnlyTheExactSubmittedVersionAndLoseItWhenTheSenderWithdraws() {
        var access = new Access(1, 7, "review", "review-id", 1, "BOARD");
        var board = new ItemRef(1, 9, CapturedBoardDescriptor.BOARD, null);
        var version = UUID.randomUUID();
        var fact = new CapturedVersionFacts.Fact(101, board.kind().value(), 7, version, 1, true);
        var facts = mock(CapturedVersionFacts.class);
        var contents = mock(CapturedContents.class);
        var stored = new CapturedWorkSource(facts);
        var note = new SnapshotIndex.Element("node", "note", "Note", null, List.of("  first", "second"));
        when(facts.boardId(board)).thenReturn(Optional.of(101L));
        when(facts.ofWorks(1, List.of(101L))).thenReturn(List.of(fact));
        when(facts.ofVersions(1, List.of(version), CapturedVersionFacts.Lock.NONE))
                .thenReturn(List.of(fact));
        when(contents.read(1, fact))
                .thenReturn(Optional.of(new CapturedContents.Content(
                        NumberedElement.of(List.of(note)),
                        List.of(),
                        CapturedExtent.WHOLE_PAGE,
                        Optional.empty(),
                        NOW)));
        when(members.mayServe(new Members.Work(1, new Members.Board(7), ServingUse.STARTED_REVIEW, NOW)))
                .thenReturn(ALLOWED);
        when(manifest.kind()).thenReturn(IntegrationKind.FIGMA);
        when(manifest.submittedKinds()).thenReturn(Set.of(board.kind()));
        when(manifest.reader(board.kind()))
                .thenReturn(Optional.of(new FigmaReviewReader(facts, contents, mock(BoardReviewGate.class))));
        when(items.find(1, 9)).thenReturn(Optional.of(new ItemIndexService.IndexedItem(board, false)));
        when(contents.expiry(1, fact)).thenReturn(Optional.of(NOW.plusSeconds(30)));
        var operations = service(new CapturedBoardDescriptor(), stored, stored, List.of(manifest));
        assertThat(operations.capture(REVIEW, "9", version.toString())).isEmpty();
        assertThat(operations.capture(access, "9", null)).isEmpty();
        assertThat(operations.capture(access, "9", UUID.randomUUID().toString()))
                .isEmpty();
        verifyNoInteractions(contents);

        var snapshot = operations.capture(access, "9", version.toString()).orElseThrow();
        assertThat(snapshot.accounts()).containsExactly(7L);
        assertThat(snapshot.sections().getFirst().entries().getFirst().text()).isEqualTo("  first\nsecond");
        assertThat(operations.permits(access, "9", snapshot.revision(), snapshot.dependencies()))
                .isTrue();
        var run = new Access(1, 7, "run", "run-id", 1, "BOARD");
        assertThat(snapshot.dependencies())
                .contains(SourceDependencies.boardSender(1, 101, 7))
                .doesNotContain(SourceDependencies.boardSender(1, 101, 8), SourceDependencies.boardSender(2, 101, 7));
        assertThat(operations.permits(run, "9", snapshot.revision(), snapshot.dependencies()))
                .isTrue();
        assertThat(operations.capture(run, "9", version.toString())).isEmpty();
        when(facts.ofVersions(1, List.of(version), CapturedVersionFacts.Lock.NONE))
                .thenReturn(
                        List.of(new CapturedVersionFacts.Fact(101, board.kind().value(), 8, version, 1, true)));
        assertThat(operations.permits(access, "9", snapshot.revision(), snapshot.dependencies()))
                .isFalse();
        assertThat(operations.capture(access, "9", version.toString())).isEmpty();
    }

    @Test
    void shouldRecheckProofsWithoutRepinningOrReplayingAnotherGrant() {
        var operations = documents();
        var snapshot = operations.capture(REVIEW, "9", null).orElseThrow();
        assertThat(snapshot.revision()).isEqualTo("v2");
        assertThat(snapshot.accounts()).containsExactly(7L, 8L);
        assertThat(snapshot.receipt()).isNotBlank().doesNotContain("exact");
        var keys = snapshot.dependencies();
        assertThat(keys)
                .contains(
                        "epoch",
                        "selection",
                        SourceDependencies.item(1, 9),
                        SourceDependencies.connection(1, 31, TOOL.name()))
                .doesNotContain(SourceDependencies.item(2, 9), SourceDependencies.connection(1, 32, TOOL.name()));
        assertThat(operations.permits(RUN, "9", "v2", keys)).isTrue();
        assertThat(operations.permits(RUN, "9", "v2", keys.subList(1, keys.size())))
                .isFalse();
        assertThat(operations.permits(RUN, "9", "v2", List.of())).isFalse();
        assertThat(operations.permits(RUN, "9", "other", keys)).isFalse();
        assertThat(operations.permits(new Access(1, 7, "run", "r", 2, "PERSONAL"), "9", "v2", keys))
                .isFalse();
        assertThat(operations.permits(new Access(1, 7, "run", "r", 1, "OPERATIONAL"), "9", "v2", keys))
                .isFalse();
        when(reader.authorize(RUN, ITEM, "v2"))
                .thenReturn(
                        Optional.of(new Proof(PROOF.expiresAt(), List.of("new-epoch", "selection"), PROOF.accounts())));
        assertThat(operations.permits(RUN, "9", "v2", keys)).isFalse();
        verify(source).pin(ITEM, null);
        verify(reader, never()).read(any(), any());
        assertThat(snapshot.sections()).isEmpty();
    }

    @Test
    void shouldBindAReviewToItsChangeAndRepositoryOnTheSameImport() {
        var tool = IntegrationKind.GITHUB;
        var descriptor = new PullRequestReviewItemDescriptor();
        var review = new ItemRef(1, 9, descriptor.kind(), 31L);
        var change = new ItemRef(1, 8, ScmItemEvents.PULL_REQUEST, 31L);
        var repo = new ItemRef(1, 7, ScmItemEvents.REPOSITORY, 31L);
        var sibling = new ItemRef(1, 7, ScmItemEvents.REPOSITORY, 32L);
        var snapshot = new ItemSnapshot(
                review,
                new ItemVersion("v2", null),
                new WorkspaceConnectionRef(tool, 1, null, 31),
                Map.of(),
                List.of(),
                new ItemLabel(9, "Review", "Review", "review", null, null, null, tool));
        var entry = new Entry(
                "review",
                "v2",
                "item/review.md",
                "Review",
                null,
                null,
                null,
                List.of(),
                descriptor.evidence().recordSource(),
                null,
                List.of());
        when(items.parentId(review)).thenReturn(Optional.of(8L));
        when(items.parentId(change)).thenReturn(Optional.of(7L));
        when(items.find(1, 8)).thenReturn(Optional.of(new ItemIndexService.IndexedItem(change, false)));
        when(items.find(1, 7)).thenReturn(Optional.of(new ItemIndexService.IndexedItem(repo, false)));
        var operations =
                imported(descriptor, tool, snapshot, new Section("record", "complete", List.of(entry), List.of()));
        var keys = operations.capture(REVIEW, "9", null).orElseThrow().dependencies();
        assertThat(keys)
                .contains(
                        SourceDependencies.item(1, 9),
                        SourceDependencies.item(1, 8),
                        SourceDependencies.item(1, 7),
                        SourceDependencies.connection(1, 31, tool.name()));
        assertThat(operations.permits(RUN, "9", "v2", keys)).isTrue();
        when(items.find(1, 7))
                .thenReturn(Optional.of(new ItemIndexService.IndexedItem(sibling, false)))
                .thenReturn(Optional.of(new ItemIndexService.IndexedItem(repo, true)))
                .thenReturn(Optional.empty());
        assertThat(operations.permits(RUN, "9", "v2", keys)).isFalse();
        assertThat(operations.permits(RUN, "9", "v2", keys)).isFalse();
        assertThat(operations.capture(REVIEW, "9", null)).isEmpty();
        verify(source).pin(review, null);
    }

    @Test
    void aSessionCannotAcquireAReviewPin() {
        assertThatIllegalArgumentException().isThrownBy(() -> new Access(1, 7, "personal", "turn", 1, "PERSONAL"));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new PinnedSources.Access(1, 7, "personal", "turn", 1, "PERSONAL"));
    }

    @Test
    void shouldNeverRedirectAnUnboundOrRemovedDocumentToASiblingTool() {
        var operations = documents();
        var snapshot = operations.capture(REVIEW, "9", null).orElseThrow();
        var other = new ItemRef(1, 9, DOCUMENT.kind(), 32L);
        var unbound = new ItemRef(1, 9, DOCUMENT.kind(), null);
        var foreign = new ItemRef(2, 9, DOCUMENT.kind(), 31L);
        when(items.find(1, 9))
                .thenReturn(Optional.of(new ItemIndexService.IndexedItem(other, false)))
                .thenReturn(Optional.of(new ItemIndexService.IndexedItem(unbound, false)))
                .thenReturn(Optional.of(new ItemIndexService.IndexedItem(foreign, false)));
        for (int attempt = 0; attempt < 3; attempt++)
            assertThat(operations.permits(RUN, "9", "v2", snapshot.dependencies()))
                    .isFalse();
        verify(reader, never()).authorize(any(), eq(other), any());
    }

    @Test
    void shouldKeepACopyWhileTheWorkGainsKeysAndEndItWhenAKeyIsGone() {
        var operations = documents();
        var keys = operations.capture(REVIEW, "9", null).orElseThrow().dependencies();
        when(reader.authorize(RUN, ITEM, "v2"))
                .thenReturn(Optional.of(
                        new Proof(PROOF.expiresAt(), List.of("epoch", "selection", "new-comment"), List.of(8L, 9L))))
                .thenReturn(Optional.of(new Proof(PROOF.expiresAt(), List.of("epoch", "new-comment"), List.of(8L))));
        assertThat(operations.permits(RUN, "9", "v2", keys)).isTrue();
        assertThat(operations.permits(RUN, "9", "v2", keys)).isFalse();
        // A list of true keys without the binding of this reader and item is not a copy of this reader.
        assertThat(operations.permits(REVIEW, "9", "v2", List.of("epoch"))).isFalse();
    }

    @Test
    void shouldNameWhatArrivedDuringACaptureAndDiscardItWhenAKeyWentAway() {
        var operations = documents();
        var grown = new Proof(PROOF.expiresAt(), List.of("epoch", "selection", "new-comment"), List.of(8L, 9L));
        when(reader.authorize(REVIEW, ITEM, "v2"))
                .thenReturn(Optional.of(PROOF))
                .thenReturn(Optional.of(grown))
                .thenReturn(Optional.of(grown))
                .thenReturn(Optional.of(PROOF));
        var snapshot = operations.capture(REVIEW, "9", null).orElseThrow();
        assertThat(snapshot.dependencies()).contains("new-comment");
        assertThat(snapshot.accounts()).contains(9L);
        assertThat(operations.capture(REVIEW, "9", null)).isEmpty();
    }

    @Test
    void shouldRejectWrongVersionsAndConnectionSubstitutionBeforeReading() {
        var operations = documents();
        when(source.pin(ITEM, new ItemVersion("old", null))).thenReturn(pinned(31));
        assertThat(operations.capture(REVIEW, "9", "old")).isEmpty();
        when(source.pin(ITEM, null)).thenReturn(pinned(32));
        assertThat(operations.capture(REVIEW, "9", null)).isEmpty();
        when(items.find(1, 9)).thenReturn(Optional.of(new ItemIndexService.IndexedItem(ITEM, true)));
        assertThat(operations.capture(REVIEW, "9", null)).isEmpty();
        verify(reader, never()).read(any(), any());
    }

    @Test
    void shouldDiscardAReadWhenPermissionEndsDuringCaptureAndRetryWithTheEarlierExpiry() {
        var operations = documents();
        var shorter = new Proof(NOW.plusSeconds(1), PROOF.dependencies(), PROOF.accounts());
        when(reader.authorize(REVIEW, ITEM, "v2"))
                .thenReturn(Optional.of(PROOF))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(shorter))
                .thenReturn(Optional.of(PROOF));
        assertThat(operations.capture(REVIEW, "9", null)).isEmpty();
        assertThat(operations.capture(REVIEW, "9", null).orElseThrow().expiresAt())
                .isEqualTo(shorter.expiresAt());
        when(reader.authorize(REVIEW, ITEM, "v2"))
                .thenReturn(Optional.of(new Proof(NOW, PROOF.dependencies(), PROOF.accounts())));
        assertThat(operations.capture(REVIEW, "9", null)).isEmpty();
    }

    @Test
    void shouldWithholdAllMetadataForAnUnavailableSourceAndPreservePartialText() {
        documents();
        var operation = SourceOperation.declare(manifest, DOCUMENT, false, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW)
                .orElseThrow();
        var stale = new Section("record", "stale", List.of(PAGE), List.of("private title"));
        var partial = new Section("document", "partial", List.of(PAGE), List.of("INCOMPLETE"));
        assertThat(operation.admit(1, List.of(stale))).isEmpty();
        assertThat(operation.admit(1, List.of(stale, partial)).orElseThrow())
                .containsExactly(new Section("record", "unavailable", List.of(), List.of()), partial);
    }

    @Test
    void shouldRefuseDuplicateOccurrencesAndUndeclaredFields() {
        documents();
        var operation = SourceOperation.declare(manifest, DOCUMENT, false, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW)
                .orElseThrow();
        var foreign = new Entry(
                "other",
                "v2",
                "notes",
                "private",
                null,
                null,
                null,
                List.of(),
                SourceKind.BOARD_ELEMENTS,
                null,
                List.of());
        try (var logged = new LogCapture(SourceOperation.class)) {
            for (var sections : List.of(
                    List.of(TEXT, TEXT),
                    List.of(new Section("document", "complete", List.of(PAGE, PAGE), List.of())),
                    List.of(new Section("document", "complete", List.of(foreign), List.of())),
                    List.of(new Section("document", "complete", List.of(PAGE), List.of("INCOMPLETE")))))
                assertThat(operation.admit(1, sections)).isEmpty();
            // Whoever runs the server learns the rule and the source, and nothing of the work.
            assertThat(logged.events("source.copy.refused"))
                    .extracting(event -> event.get("source.rule"))
                    .containsExactly(
                            "SCOPE_UNKNOWN_OR_REPEATED",
                            "ENTRY_REPEATED",
                            "SOURCE_NOT_ALLOWED",
                            "COMPLETE_WITH_OMISSIONS");
            assertThat(logged.events("source.copy.refused").get(2))
                    .containsOnly(
                            Map.entry("event.name", "source.copy.refused"),
                            Map.entry("workspace.id", "1"),
                            Map.entry("integration.kind", TOOL.name()),
                            Map.entry("source.rule", "SOURCE_NOT_ALLOWED"),
                            Map.entry("source.section", "document"),
                            Map.entry("source.kind", SourceKind.BOARD_ELEMENTS.value()));
        }
    }

    @Test
    void shouldRefuseDisabledToolsMissingProofsAndAiWithdrawal() {
        var operations = documents();
        when(connections.tools()).thenReturn(Map.of());
        assertThat(operations.capture(REVIEW, "9", null)).isEmpty();
        when(connections.tools())
                .thenReturn(Map.of(
                        TOOL.path(), new Connections.Tool(true, TOOL.family().name(), TOOL.displayName())));
        when(source.permits(ITEM, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW)).thenReturn(false);
        assertThat(operations.capture(REVIEW, "9", null)).isEmpty();
        when(source.permits(ITEM, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW)).thenReturn(true);
        when(reader.authorize(REVIEW, ITEM, "v2")).thenReturn(Optional.empty());
        assertThat(operations.capture(REVIEW, "9", "v2")).isEmpty();
        when(members.mayServe(any())).thenReturn(new ServingAnswer.Ended(ServingAnswer.EndReason.NOT_A_MEMBER));
        assertThat(operations.capture(REVIEW, "9", null)).isEmpty();
        verify(source, never()).pin(any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "0", "09", "-9", " 9", "+9", "9223372036854775808", "10000000000000000000"})
    void shouldRequireCanonicalWorkKeys(String work) {
        assertThat(documents().capture(REVIEW, work, null)).isEmpty();
        verifyNoInteractions(items);
    }

    @Test
    void shouldRequireTheOriginalGrantAndAnIndependentGrantForIdenticalContent() {
        var operations = documents();
        var peer = new Access(1, 8, "review", "review-id", 1, "PERSONAL");
        var original = new Proof(PROOF.expiresAt(), PROOF.dependencies(), PROOF.accounts(), "record-v2");
        when(reader.authorize(REVIEW, ITEM, "v2")).thenReturn(Optional.of(original));
        var dependencies = operations.capture(REVIEW, "9", null).orElseThrow().dependencies();
        assertThat(operations.permitsReader(REVIEW, 7, "9", "v2", dependencies)).isTrue();
        assertThat(operations.permitsReader(REVIEW, 0, "9", "v2", dependencies)).isFalse();
        assertThat(operations.permitsReader(REVIEW, 8, "9", "v2", dependencies)).isFalse();
        when(reader.authorize(peer, ITEM, "v2"))
                .thenReturn(Optional.of(new Proof(PROOF.expiresAt(), List.of("peer"), PROOF.accounts(), "partial")));
        assertThat(operations.permitsReader(REVIEW, 8, "9", "v2", dependencies)).isFalse();
        when(reader.authorize(peer, ITEM, "v2"))
                .thenReturn(Optional.of(new Proof(PROOF.expiresAt(), List.of("peer"), PROOF.accounts(), "record-v2")));
        assertThat(operations.permitsReader(REVIEW, 8, "9", "v2", dependencies)).isTrue();
        assertThat(operations.permitsReader(REVIEW, 8, "9", "v2", List.of("forged")))
                .isFalse();
        when(reader.authorize(REVIEW, ITEM, "v2")).thenReturn(Optional.empty());
        assertThat(operations.permitsReader(REVIEW, 8, "9", "v2", dependencies)).isFalse();
    }

    @Test
    void shouldKeepASavedCaseAfterItsWorkChangedAndOnlyWhileItsPeopleAndAccessStand() {
        var operations = documents();
        var admin = new Access(1, 7, "case", "case-id", 1, "OPERATIONAL");
        var accounts = List.of(7L, 8L);
        when(source.pin(ITEM, new ItemVersion("v2", null))).thenReturn(pinned(31));
        when(reader.standing(admin, ITEM)).thenReturn(standing("connected"));
        when(people.findAll(Set.of(7L, 8L))).thenReturn(chose(AiChoice.CLOUD, Account.Status.ACTIVE));
        var session = operations.capture(admin, "9", "v2").orElseThrow().dependencies();
        var saved = operations.captureCase(admin, "9", "v2").orElseThrow();
        assertThat(saved.sections()).isEmpty();
        verify(reader, never()).read(any(), any());
        var copy = saved.dependencies();
        // An erasure finds the copy by the same keys as any other copy.
        assertThat(copy).contains("epoch", "selection", SourceDependencies.item(1, 9));

        when(reader.authorize(any(), any(), eq("v2"))).thenReturn(Optional.empty());
        assertThat(operations.permits(admin, "9", "v2", copy)).isFalse();
        assertThat(operations.permitsCase(admin, "9", accounts, copy)).isTrue();
        assertThat(operations.permitsCase(admin, "9", accounts, session)).isFalse();
        assertThat(operations.permitsCase(admin, "9", accounts, copy.subList(1, copy.size())))
                .isFalse();
        assertThat(operations.permitsCase(new Access(1, 8, "case", "case-id", 1, "OPERATIONAL"), "9", accounts, copy))
                .isFalse();
        assertThat(operations.permitsCase(REVIEW, "9", accounts, copy)).isFalse();

        when(people.findAll(Set.of(7L, 8L)))
                .thenReturn(chose(AiChoice.NO_AI, Account.Status.ACTIVE))
                .thenReturn(chose(AiChoice.CLOUD, Account.Status.DELETING))
                .thenReturn(chose(AiChoice.CLOUD, Account.Status.ACTIVE));
        assertThat(operations.permitsCase(admin, "9", accounts, copy)).isFalse();
        assertThat(operations.permitsCase(admin, "9", accounts, copy)).isFalse();
        assertThat(operations.permitsCase(admin, "9", accounts, copy)).isTrue();

        when(reader.standing(admin, ITEM))
                .thenReturn(standing("connected again"))
                .thenReturn(Optional.of(new Standing(NOW, "connected")))
                .thenReturn(Optional.empty());
        for (int attempt = 0; attempt < 3; attempt++)
            assertThat(operations.permitsCase(admin, "9", accounts, copy)).isFalse();
    }

    private static Optional<Standing> standing(String key) {
        return Optional.of(new Standing(NOW.plusSeconds(60), key));
    }

    private static Map<Long, People.AccountView> chose(AiChoice choice, Account.Status status) {
        return Map.of(
                7L,
                new People.AccountView(7, Account.Status.ACTIVE, "Admin", null, null, true),
                8L,
                new People.AccountView(8, status, "Writer", choice, NOW, true));
    }

    private SourceOperations documents() {
        return imported(DOCUMENT, TOOL, pinned(31), TEXT);
    }

    private SourceOperations imported(ItemDescriptor descriptor, IntegrationKind tool, ItemSnapshot pin, Section text) {
        var item = pin.item();
        when(members.mayServe(any())).thenReturn(ALLOWED);
        when(items.find(item.workspaceId(), item.itemId()))
                .thenReturn(Optional.of(new ItemIndexService.IndexedItem(item, false)));
        when(connections.tools())
                .thenReturn(Map.of(
                        tool.path(), new Connections.Tool(true, tool.family().name(), tool.displayName())));
        when(manifest.kind()).thenReturn(tool);
        when(manifest.reviewContribution()).thenReturn(new ReviewContribution(Set.of(item.kind()), Set.of(), Map.of()));
        when(manifest.reader(item.kind())).thenReturn(Optional.of(reader));
        when(source.kinds()).thenReturn(Set.of(item.kind()));
        when(source.permits(item, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW)).thenReturn(true);
        when(source.supports(item)).thenReturn(true);
        when(source.pin(item, null)).thenReturn(pin);
        when(reader.authorize(any(), any(), any())).thenReturn(Optional.of(PROOF));
        when(reader.read(REVIEW, pin)).thenReturn(List.of(text));
        return service(descriptor, source, source, List.of(manifest));
    }

    private ItemSnapshot pinned(long connectionId) {
        return new ItemSnapshot(
                ITEM,
                new ItemVersion("v2", null),
                new WorkspaceConnectionRef(TOOL, 1, null, connectionId),
                Map.of(),
                List.of(),
                new ItemLabel(9, "Draft", "Draft", "document", null, null, null, TOOL));
    }

    private SourceOperations service(
            ItemDescriptor descriptor,
            WorkPins itemSource,
            ItemSourceAccess access,
            List<SourceOperationManifest> tools) {
        var manifests = new IntegrationManifestRegistry(List.copyOf(tools));
        var descriptors = new ItemDescriptorRegistry(List.of(descriptor));
        StoredWorkReads stored = mock();
        when(stored.pins(any()))
                .thenAnswer(call -> Optional.of(itemSource).filter(p -> p.supports(call.getArgument(0))));
        when(stored.permissions(any()))
                .thenAnswer(
                        call -> Optional.of(access).filter(check -> ItemSourceAccess.owns(check, call.getArgument(0))));
        return new AdmittedSourceOperations(
                items,
                new WorkReferences(manifests, descriptors),
                manifests,
                connections,
                readers,
                descriptors,
                stored,
                members,
                people,
                clock);
    }
}
