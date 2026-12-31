package de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.GitLabDeletedItems;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.Project;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent.ReviewSubmitted;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class GitLabLineReviewTest extends BaseUnitTest {

    @Test
    void anotherPersonsLineCommentStartsAReview() {
        assertThat(comment(42L)).singleElement().satisfies(event -> {
            assertThat(event.review().id()).isEqualTo(81L);
            assertThat(event.review().authorId()).isEqualTo(42L);
            assertThat(event.review().pullRequestId()).isEqualTo(12L);
            assertThat(event.repeated()).isFalse();
        });
    }

    @Test
    void theAuthorsOwnLineCommentStartsNoReview() {
        assertThat(comment(41L)).isEmpty();
    }

    private static List<ReviewSubmitted> comment(long person) {
        var project = new Project();
        project.setId(7L);
        project.setNativeId(107L);
        project.setProviderId(2L);
        project.setPathWithNamespace("course/project");
        var request = new MergeRequest();
        request.setId(12L);
        request.setNativeId(112L);
        request.setProviderId(2L);
        request.setProject(project);
        request.setAuthor(user(41L));
        var users = mock(GitLabUserService.class);
        when(users.findOrCreateReportedUser(121L, 2L)).thenReturn(user(person));
        var discussions = mock(DiscussionRepository.class);
        var discussion = new Discussion(request);
        discussion.setNativeId("discussion");
        discussion.setId(81L);
        when(discussions.find(12L, "discussion")).thenReturn(Optional.of(discussion));
        var notes = mock(NoteRepository.class);
        var events = new ArrayList<Object>();
        var processor = new GitLabNoteProcessor(
                users,
                mock(UserRepository.class),
                notes,
                discussions,
                mock(GitLabDeletedItems.class),
                mock(ItemIndexService.class),
                events::add);
        var saved = new ArrayList<Note>();
        when(notes.save(any(Note.class))).thenAnswer(call -> {
            Note note = call.getArgument(0);
            note.setId(51L);
            saved.add(note);
            return note;
        });
        when(notes.findFirstByDiscussion_IdOrderByCreatedAtAscNativeIdAsc(81L))
                .thenAnswer(call -> saved.stream().findFirst());
        var position = new NotePosition("File.java", "File.java", null, 3, "head", null);
        var data = new GitLabNoteProcessor.NoteData(
                151L, "Check the boundary", null, 121L, Instant.EPOCH, Instant.EPOCH, "discussion", position, "head");
        var result = processor.storeDelivered(data, request, null, ProcessingContext.forWebhook(1L, project, "create"));
        assertThat(result.outcome()).isEqualTo(GitLabNoteProcessor.Outcome.STORED);
        return events.stream()
                .filter(ReviewSubmitted.class::isInstance)
                .map(ReviewSubmitted.class::cast)
                .toList();
    }

    private static User user(long id) {
        var user = new User();
        user.setId(id);
        user.setType(User.Type.USER);
        return user;
    }
}
