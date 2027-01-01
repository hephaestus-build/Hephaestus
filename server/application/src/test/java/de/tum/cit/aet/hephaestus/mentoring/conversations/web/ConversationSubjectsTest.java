package de.tum.cit.aet.hephaestus.mentoring.conversations.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.queries.AdmittedWorkItemDTO;
import de.tum.cit.aet.hephaestus.context.queries.AdmittedWorkService;
import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationSubjectDTO;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import jakarta.validation.Validation;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import tools.jackson.databind.json.JsonMapper;

class ConversationSubjectsTest extends BaseUnitTest {
    private static final long WORKSPACE = 11;
    private static final IntegrationKind TOOL =
            new IntegrationKind("QUILLROOM", IntegrationFamily.DOCUMENTATION, "Quillroom");

    private final JsonMapper json = new JsonMapper();
    private final AdmittedWorkService work = mock(AdmittedWorkService.class);
    private final ConversationSubjects subjects = new ConversationSubjects(work);

    @BeforeEach
    void signIn() {
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("token")
                        .header("alg", "none")
                        .subject("7")
                        .jti(UUID.randomUUID().toString())
                        .build()));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    static AdmittedWorkItemDTO item(long id) {
        var reference = new ProviderReference.Visible(
                "AVAILABLE",
                "native",
                "outline.document",
                ProviderReference.Origin.connection(7L, TOOL, "https://docs.example"),
                new ProviderReference.Noun("page", "pages"),
                null,
                "Visible page",
                null,
                null,
                null,
                null,
                null,
                null);
        return new AdmittedWorkItemDTO(Long.toString(id), "outline.document", reference, null, null);
    }

    @Test
    void shouldKeepTheAddressOfAPartWithEachColonOfItsId() {
        when(work.shown(eq(WORKSPACE), any(), eq(List.of(42L)))).thenReturn(Map.of(42L, item(42)));
        assertThat(subjects.asked(WORKSPACE, new ConversationSubjectDTO("42", "file:src/a:b.ts:NEW:9", "r42")))
                .isEqualTo(json.readTree("""
                        {"item":"42","part":{"kind":"file","id":"src/a:b.ts:NEW:9"},"revision":"r42"}
                        """));
        assertThat(subjects.asked(WORKSPACE, new ConversationSubjectDTO("42", null, null)))
                .isEqualTo(json.readTree("{\"item\":\"42\"}"));
    }

    @Test
    void shouldGiveOneRefusalForWorkThatIsClosedToThePersonAndForAnIdThatNoItemCanHave() {
        when(work.shown(eq(WORKSPACE), any(), anyCollection())).thenReturn(Map.of());
        for (var id : List.of("42", "9999999999999999999"))
            assertThatThrownBy(() -> subjects.asked(WORKSPACE, new ConversationSubjectDTO(id, "comment:1", null)))
                    .isInstanceOf(EntityNotFoundException.class)
                    .hasMessage("This work is unavailable.");
    }

    @Test
    void shouldAskOnceForAllMessagesAndHideThePartOfWorkThatClosed() {
        var open = json.readTree("""
                {"about":{"item":"42","part":{"kind":"file","id":"src/a.ts:NEW:9"},"revision":"r42"}}
                """);
        var closed = json.readTree("""
                {"about":{"item":"43","part":{"kind":"file","id":"secret/plan.md:NEW:9"},"revision":"r43"}}
                """);
        when(work.shown(eq(WORKSPACE), any(), anyCollection())).thenReturn(Map.of(42L, item(42)));
        var shown = subjects.shown(WORKSPACE, List.of(open, json.createObjectNode(), closed, open));
        verify(work).shown(eq(WORKSPACE), any(), eq(Set.of(42L, 43L)));
        assertThat(shown.apply(open.required("about"))).satisfies(subject -> {
            assertThat(subject.part()).isEqualTo("file:src/a.ts:NEW:9");
            assertThat(subject.revision()).isEqualTo("r42");
            assertThat(subject.reference()).isEqualTo(item(42).reference());
        });
        assertThat(shown.apply(closed.required("about"))).satisfies(subject -> {
            assertThat(subject.part()).isNull();
            assertThat(subject.revision()).isNull();
            assertThat(subject.reference()).isEqualTo(ProviderReference.UNAVAILABLE);
        });
    }

    @Test
    void shouldAskNoToolForMessagesThatAreAboutNoWork() {
        subjects.shown(WORKSPACE, List.of(json.createObjectNode()));
        verifyNoInteractions(work);
    }

    static Stream<Arguments> refused() {
        return Stream.of(
                Arguments.of("0", null, null),
                Arguments.of("-4", null, null),
                Arguments.of("12345678901234567890", null, null),
                Arguments.of("42", "file", null),
                Arguments.of("42", "File:a", null),
                Arguments.of("42", "file:", null),
                Arguments.of("42", "file:" + "a".repeat(508), null),
                Arguments.of("42", "passage:a\0b", null),
                Arguments.of("42", null, ""),
                Arguments.of("42", null, "r".repeat(513)));
    }

    @ParameterizedTest
    @MethodSource("refused")
    void shouldRefuseAMalformedOrTooLargeAddress(String item, String part, String revision) {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            assertThat(factory.getValidator().validate(new ConversationSubjectDTO(item, part, revision)))
                    .isNotEmpty();
        }
    }

    @Test
    void shouldAcceptTheLongestAddress() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            assertThat(factory.getValidator()
                            .validate(new ConversationSubjectDTO(
                                    "9223372036854775807", "file:" + "a".repeat(507), "r".repeat(512))))
                    .isEmpty();
        }
    }
}
