package de.tum.cit.aet.hephaestus.work.scm.gitlab.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.dto.GitLabWebhookLabel;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.dto.GitLabWebhookUser;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.workspaces.scm.gitlab.common.GitLabProperties;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import tools.jackson.databind.ObjectMapper;

@Tag("unit")
class BaseGitLabProcessorTest extends BaseUnitTest {

    @Mock
    private GitLabUserService gitLabUserService;

    @Mock
    private UserRepository userRepository;

    @Mock
    private LabelRepository labelRepository;

    private TestProcessor processor;
    private Repository testRepo;

    @BeforeEach
    void setUp() {
        GitLabProperties properties = new GitLabProperties(
                "https://gitlab.lrz.de",
                Duration.ofSeconds(30),
                Duration.ofSeconds(60),
                Duration.ofMillis(200),
                Duration.ofMinutes(5));

        processor = new TestProcessor(gitLabUserService, userRepository, labelRepository, properties);

        IdentityProvider gitLabProvider = new IdentityProvider();
        gitLabProvider.setId(2L);
        gitLabProvider.setType(IdentityProviderType.GITLAB);
        gitLabProvider.setServerUrl("https://gitlab.lrz.de");

        testRepo = new Repository();
        testRepo.setId(-246765L);
        testRepo.setNameWithOwner("hephaestustest/demo-repository");
        testRepo.setProviderId(Objects.requireNonNull(gitLabProvider.getId()));
    }

    @Nested
    class TimestampParsing {

        @Test
        void parsesIso8601() {
            Instant result = processor.callParseGitLabTimestamp("2026-01-31T18:03:35Z");

            assertThat(result).isNotNull();
            assertThat(result.toString()).isEqualTo("2026-01-31T18:03:35Z");
        }

        @Test
        void parsesIso8601WithOffset() {
            Instant result = processor.callParseGitLabTimestamp("2026-01-31T19:03:35+01:00");

            assertThat(result).isNotNull();
            assertThat(result.toString()).isEqualTo("2026-01-31T18:03:35Z");
        }

        @Test
        void parsesWebhookFormat() {
            Instant result = processor.callParseGitLabTimestamp("2026-01-31 19:03:35 +0100");

            assertThat(result).isNotNull();
            assertThat(result.toString()).isEqualTo("2026-01-31T18:03:35Z");
        }

        @Test
        void parsesWebhookFormatNoTimezone() {
            Instant result = processor.callParseGitLabTimestamp("2026-01-31 19:03:35");

            assertThat(result).isNotNull();
            // Defaults to UTC offset 0
            assertThat(result.toString()).isEqualTo("2026-01-31T19:03:35Z");
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"  ", "\t"})
        void returnsNullForNullOrBlank(String input) {
            Instant result = processor.callParseGitLabTimestamp(input);
            assertThat(result).isNull();
        }

        @Test
        void returnsNullForUnparseable() {
            Instant result = processor.callParseGitLabTimestamp("not-a-timestamp");
            assertThat(result).isNull();
        }
    }

    @Nested
    class WebhookUserResolution {

        @Test
        void findsOrCreatesUserFromWebhook() {
            User user = new User();
            user.setId(-90001L);
            user.setLogin("ab12cde");

            GitLabWebhookUser dto =
                    new GitLabWebhookUser(90001L, "ab12cde", "Muster, Max (Erika)", "https://avatar.url", null);

            when(gitLabUserService.findOrCreateUser(dto, 1L)).thenReturn(user);

            User result = processor.callFindOrCreateUser(dto);

            assertThat(result).isNotNull();
            assertThat(result.getId()).isEqualTo(-90001L);
            assertThat(result.getLogin()).isEqualTo("ab12cde");
        }

        @Test
        void returnsNullForNullUser() {
            User result = processor.callFindOrCreateUser((GitLabWebhookUser) null);
            assertThat(result).isNull();
        }

        @Test
        void returnsNullForNullUserId() {
            GitLabWebhookUser dto = new GitLabWebhookUser(null, "ab12cde", "Muster, Max (Erika)", null, null);
            User result = processor.callFindOrCreateUser(dto);
            assertThat(result).isNull();
        }

        @Test
        void returnsNullForNullUsername() {
            GitLabWebhookUser dto = new GitLabWebhookUser(90001L, null, "Muster, Max (Erika)", null, null);
            User result = processor.callFindOrCreateUser(dto);
            assertThat(result).isNull();
        }
    }

    @Nested
    class Assignees {

        @Test
        void shouldAssignNoErasedPersonAndKeepTheOthers() {
            User erased = new User();
            erased.setId(-90002L);
            User other = new User();
            other.setId(-90003L);
            GitLabWebhookUser erasedDto = new GitLabWebhookUser(90002L, "erased", "Erased", null, null);
            GitLabWebhookUser otherDto = new GitLabWebhookUser(90003L, "other", "Other", null, null);
            when(gitLabUserService.erased(1L, 90002L)).thenReturn(true);
            when(gitLabUserService.findOrCreateUser(otherDto, 1L)).thenReturn(other);
            Set<User> assignees = new HashSet<>(Set.of(erased));

            boolean changed = processor.callUpdateAssignees(List.of(erasedDto, otherDto), assignees);

            assertThat(changed).isTrue();
            assertThat(assignees).containsExactly(other);
            verify(gitLabUserService, never()).findOrCreateUser(erasedDto, 1L);
        }

        @Test
        void shouldSkipANullEntryAndKeepTheOtherAssignees() {
            User other = new User();
            other.setId(-90004L);
            GitLabWebhookUser otherDto = new GitLabWebhookUser(90004L, "other", "Other", null, null);
            when(gitLabUserService.findOrCreateUser(otherDto, 1L)).thenReturn(other);
            // A webhook body can hold a null entry; Jackson keeps it in the list.
            List<GitLabWebhookUser> listed = Arrays.asList(new ObjectMapper()
                    .readValue(
                            "[null, {\"id\": 90004, \"username\": \"other\", \"name\": \"Other\"}]",
                            GitLabWebhookUser[].class));
            Set<User> assignees = new HashSet<>();

            boolean changed = processor.callUpdateAssignees(listed, assignees);

            assertThat(changed).isTrue();
            assertThat(assignees).containsExactly(other);
        }
    }

    @Nested
    class GraphQLUserResolution {

        @Test
        void findsOrCreatesUserFromGraphQL() {
            User user = new User();
            user.setId(-90001L);

            GitLabUserLookup expectedLookup = GitLabUserLookup.of(
                    "gid://gitlab/User/90001",
                    "ab12cde",
                    "Muster, Max (Erika)",
                    "https://avatar.url",
                    "https://gitlab.lrz.de/ab12cde",
                    null);
            when(gitLabUserService.findOrCreateUser(expectedLookup, 1L)).thenReturn(user);

            User result = processor.callFindOrCreateUser(
                    "gid://gitlab/User/90001",
                    "ab12cde",
                    "Muster, Max (Erika)",
                    "https://avatar.url",
                    "https://gitlab.lrz.de/ab12cde");

            assertThat(result).isNotNull();
            assertThat(result.getId()).isEqualTo(-90001L);
        }

        @Test
        void returnsNullForInvalidGlobalId() {
            User result = processor.callFindOrCreateUser("invalid", "ab12cde", "Muster, Max (Erika)", null, null);
            assertThat(result).isNull();
        }

        @Test
        void returnsNullForNullGlobalId() {
            User result = processor.callFindOrCreateUser(null, "ab12cde", "Muster, Max (Erika)", null, null);
            assertThat(result).isNull();
        }
    }

    @Nested
    class LabelResolution {

        @Test
        void returnsExistingLabel() {
            Label existing = new Label();
            existing.setId(-85907L);
            existing.setName("enhancement");

            when(labelRepository.findByRepositoryIdAndName(testRepo.getId(), "enhancement"))
                    .thenReturn(Optional.of(existing));

            GitLabWebhookLabel dto = new GitLabWebhookLabel(85907L, "enhancement", "#a2eeef");
            Label result = processor.callFindOrCreateLabel(dto, testRepo);

            assertThat(result).isSameAs(existing);
            verify(labelRepository, never()).insertIfAbsent(anyLong(), anyLong(), anyString(), anyString(), anyLong());
        }

        @Test
        void createsNewLabelWithNativeId() {
            Label created = new Label();
            created.setId(85907L);
            created.setName("enhancement");

            when(labelRepository.findByRepositoryIdAndName(testRepo.getId(), "enhancement"))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(created));
            when(labelRepository.insertIfAbsent(85907L, 2L, "enhancement", "#a2eeef", testRepo.getId()))
                    .thenReturn(1);

            GitLabWebhookLabel dto = new GitLabWebhookLabel(85907L, "enhancement", "#a2eeef");
            Label result = processor.callFindOrCreateLabel(dto, testRepo);

            assertThat(result).isNotNull();
            assertThat(result.getId()).isEqualTo(85907L);
        }

        @Test
        void returnsNullForNullLabel() {
            Label result = processor.callFindOrCreateLabel((GitLabWebhookLabel) null, testRepo);
            assertThat(result).isNull();
        }

        @Test
        void returnsNullForBlankTitle() {
            GitLabWebhookLabel dto = new GitLabWebhookLabel(85907L, "  ", "#a2eeef");
            Label result = processor.callFindOrCreateLabel(dto, testRepo);
            assertThat(result).isNull();
        }
    }

    @Nested
    class IdMapping {

        @ParameterizedTest(name = "toEntityId({0}) = {1}")
        @CsvSource({"1, 1", "42, 42", "90001, 90001", "422296, 422296"})
        void returnsRawIds(long rawId, long expectedEntityId) {
            assertThat(GitLabSyncConstants.toEntityId(rawId)).isEqualTo(expectedEntityId);
        }

        @ParameterizedTest(name = "extractEntityId(\"{0}\") = {1}")
        @CsvSource({
            "gid://gitlab/User/90001, 90001",
            "gid://gitlab/Issue/422296, 422296",
            "gid://gitlab/Project/246765, 246765",
            "gid://gitlab/Label/85907, 85907",
        })
        void extractsNumericIds(String globalId, long expectedEntityId) {
            assertThat(GitLabSyncConstants.extractEntityId(globalId)).isEqualTo(expectedEntityId);
        }
    }

    private static class TestProcessor extends BaseGitLabProcessor {

        TestProcessor(
                GitLabUserService gitLabUserService,
                UserRepository userRepository,
                LabelRepository labelRepository,
                GitLabProperties gitLabProperties) {
            super(gitLabUserService, userRepository, labelRepository, gitLabProperties);
        }

        @Nullable
        Instant callParseGitLabTimestamp(String timestamp) {
            return parseGitLabTimestamp(timestamp);
        }

        @Nullable
        User callFindOrCreateUser(@Nullable GitLabWebhookUser dto) {
            return findOrCreateUser(dto, 1L);
        }

        @Nullable
        User callFindOrCreateUser(
                @Nullable String globalId,
                String username,
                String name,
                @Nullable String avatarUrl,
                @Nullable String webUrl) {
            return findOrCreateUser(GitLabUserLookup.of(globalId, username, name, avatarUrl, webUrl, null), 1L);
        }

        boolean callUpdateAssignees(List<GitLabWebhookUser> dtos, Set<User> assignees) {
            return updateAssignees(dtos, assignees, 1L);
        }

        @Nullable
        Label callFindOrCreateLabel(@Nullable GitLabWebhookLabel dto, Repository repository) {
            return findOrCreateLabel(dto, repository);
        }
    }
}
