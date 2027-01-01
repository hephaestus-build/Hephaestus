package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.RepositoryTreeContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmCapturePreparation;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class ScmItemRecordTest extends BaseUnitTest {
    private static final String BASE = "a".repeat(40), HEAD = "b".repeat(40);
    private final JsonMapper mapper = new JsonMapper();

    private final ScmRepositoryAccess access = mock(ScmRepositoryAccess.class);
    private final ScmItemAccess items = mock(ScmItemAccess.class);
    private final ScmWorkLookup workLookup = mock(ScmWorkLookup.class);
    private final ScmItemService service = new ScmItemService(
            items,
            access,
            workLookup,
            mock(IssueEvidenceVersion.class),
            mapper,
            mock(ScmWorkCapture.class),
            mock(ScmGitTree.class),
            mock(ScmRetainedOccasionEvidence.class),
            new ScmItemTransactions(),
            Clock.systemUTC());

    @ParameterizedTest
    @ValueSource(strings = {"github.issue", "github.pull_request", "github.pull_request_review"})
    void shouldReadTheGovernedRecordBytesWithoutCallingMirrors(String value) {
        var pinned = snapshot(value);
        var record = mapper.createObjectNode();
        record.put("body", "Captured words\nQuoted β");
        record.put("commit_sha", HEAD);
        String path = "context/metadata.json";
        var source = service;
        assertThat(source.record(pinned, Map.of(path, mapper.writeValueAsBytes(record))))
                .isEqualTo(record);
        verifyNoInteractions(items, access, workLookup);
    }

    /**
     * A request is built in this process from this build's contract and is never stored, so another contract is a defect:
     * it fails as one and never counts as an invalid record of the work, whose alert would fire on a deploy.
     */
    @Test
    void shouldRefuseARequestOfAnotherCaptureContractAsADefect() {
        var pinned = snapshot("github.pull_request");
        var request = new CaptureRequest(
                UUID.randomUUID(), UUID.randomUUID(), 0, Set.of(RepositoryTreeContentSource.KIND), "2.0.0", 3);

        assertThatThrownBy(() -> service.captureEach(pinned, List.of(request), ScmCapturePreparation.fromMirror()))
                .isExactlyInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unsupported capture contract");
    }

    @Test
    void shouldRefuseMissingOrMalformedGovernedBytesWithoutFallingBackToCurrentState() {
        var pinned = snapshot("github.issue");
        var source = service;
        for (var files : List.<Map<String, byte[]>>of(
                Map.of(),
                Map.of("context/metadata.json", new byte[0]),
                Map.of("context/metadata.json", "null".getBytes(StandardCharsets.UTF_8)),
                Map.of("context/metadata.json", "{} {}".getBytes(StandardCharsets.UTF_8)),
                Map.of("context/metadata.json", "[1]".getBytes(StandardCharsets.UTF_8)),
                Map.of("context/metadata.json", "invalid JSON".getBytes(StandardCharsets.UTF_8)))) {
            assertThatThrownBy(() -> source.record(pinned, files))
                    .isInstanceOfSatisfying(
                            ItemCaptureException.class,
                            failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.STORED_RECORD_INVALID));
        }
        verifyNoInteractions(items, access, workLookup);
    }

    @Test
    void shouldPropagateProgrammingFailuresWithoutCallingThemMalformedRecords() {
        var brokenMapper = mock(ObjectMapper.class);
        var failure = new NullPointerException("Invalid reader configuration");
        when(brokenMapper.reader()).thenThrow(failure);
        ReflectionTestUtils.setField(service, "mapper", brokenMapper);

        assertThatThrownBy(() -> service.record(snapshot("github.issue"), Map.of("context/metadata.json", new byte[0])))
                .isSameAs(failure);
    }

    private ItemSnapshot snapshot(String value) {
        ItemKind kind = new ItemKind(value);
        ItemRef item = new ItemRef(1, 2, kind, 1L);
        ItemVersion version = switch (value) {
            case "github.pull_request" -> ScmVersion.pullRequest(BASE, HEAD, "Title", null);
            case "github.pull_request_review" ->
                ScmVersion.pullRequestReview(
                        BASE, HEAD, "Title", null, new ScmVersion.ReviewContent(HEAD, "Review", "COMMENTED"));
            default -> new ItemVersion("opaque", null);
        };
        return ItemFixtures.snapshot(item, Map.of())
                .version(version)
                .integration(new WorkspaceConnectionRef(IntegrationKind.GITHUB, 1, null, 1L))
                .label(ItemFixtures.label()
                        .itemId(2)
                        .title("Work")
                        .noun("item")
                        .integration(IntegrationKind.GITHUB)
                        .build())
                .build();
    }
}
