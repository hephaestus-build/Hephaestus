package de.tum.cit.aet.hephaestus.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.DeliveredCommentLookupService;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PostedComments;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubCommentReferences;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabCommentReferences;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.quality.Strictness;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

class CommentLinkTest extends BaseUnitTest {
    private final DeliveredCommentLookupService links = new DeliveredCommentLookupService(
            mock(PostedComments.class),
            mock(ScmItemQueryRepository.class),
            mock(StoredWorkReader.class),
            List.of(new GitHubCommentReferences(), new GitLabCommentReferences()));

    @ParameterizedTest
    @CsvSource({
        "GITHUB,https://github.com/acme/shop/pull/42,issue:7,issuecomment-7",
        "GITHUB,https://github.com/acme/shop/pull/42,review:8,discussion_r8",
        "GITLAB,https://gitlab.com/acme/shop/-/merge_requests/42,note:9,note_9",
    })
    void shouldOpenTheCommentOnThePageOfItsWork(String provider, String url, String receipt, String fragment) {
        assertThat(links.link(work(provider, url), receipt)).isEqualTo(url + "#" + fragment);
    }

    /** Both tools recorded the address that they give to a comment. Ours must be the same one. */
    @ParameterizedTest
    @CsvSource({
        "GITHUB,integrations/github/pull_request_review_comment.created.json,/comment,html_url,review:",
        "GITLAB,integrations/gitlab/note.mergerequest.create.json,/object_attributes,url,note:",
    })
    void shouldGiveTheAddressThatTheToolItselfGives(
            String provider, String payload, String comment, String address, String prefix) throws IOException {
        var recorded = JsonMapper.shared()
                .readTree(new ClassPathResource(payload).getContentAsByteArray())
                .at(comment);
        String url = recorded.required(address).asString();
        String page = url.substring(0, url.indexOf('#'));
        String receipt = prefix + recorded.required("id").asLong();

        assertThat(links.link(work(provider, page), receipt)).isEqualTo(url);
    }

    @Test
    void shouldGiveNoAddressForAnotherReceiptOrForWorkThatTheReaderCannotOpen() {
        var url = "https://github.com/acme/shop/pull/42";
        assertThat(links.link(work("GITHUB", url), "reaction:7")).isNull();
        assertThat(links.link(work("GITHUB", url), "issue:7?x")).isNull();
        assertThat(links.link(work("SLACK", "https://acme.slack.com/archives/C1"), "1735.01"))
                .isNull();
        assertThat(links.link(work("GITHUB", null), "issue:7")).isNull();
        assertThat(links.link(ProviderReference.UNAVAILABLE, "issue:7")).isNull();
    }

    private static ProviderReference work(String provider, @Nullable String url) {
        var work = mock(ProviderReference.Visible.class, withSettings().strictness(Strictness.LENIENT));
        when(work.url()).thenReturn(url);
        when(work.origin()).thenReturn(new ProviderReference.Origin("3", provider, provider, null));
        return work;
    }
}
