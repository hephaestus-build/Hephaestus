package de.tum.cit.aet.hephaestus.work.scm.gitlab.issuecomment.dto;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** A note's payload names its parent several times. A note is stored only where all of them agree. */
class GitLabNoteEventDTOTest extends BaseUnitTest {

    private static final long PROJECT = 246765L;

    private final JsonMapper mapper = JsonMapper.builder().build();

    @ParameterizedTest
    @ValueSource(strings = {"note.issue.create", "note.mergerequest.create"})
    void shouldNameTheParentWhenAllIdentifiersAgree(String fixture) throws IOException {
        var payload = payload(fixture);

        assertThat(namesParent(payload)).isTrue();
        assertThat(event(payload).namesParentIn(PROJECT + 1))
                .as("another admitted project")
                .isFalse();
    }

    @ParameterizedTest
    @CsvSource({
        "note.mergerequest.create,merge_request,id",
        "note.mergerequest.create,merge_request,iid",
        "note.mergerequest.create,merge_request,target_project_id",
        "note.issue.create,issue,id",
        "note.issue.create,issue,iid",
        "note.issue.create,issue,project_id",
        "note.mergerequest.create,project,id",
        "note.mergerequest.create,object_attributes,id",
        "note.mergerequest.create,object_attributes,noteable_id",
        "note.mergerequest.create,object_attributes,project_id",
        "note.mergerequest.create,object_attributes,noteable_type"
    })
    void shouldNotGuessTheParentWhenAnIdentifierIsMissing(String fixture, String object, String field)
            throws IOException {
        var payload = payload(fixture);
        ((ObjectNode) payload.get(object)).remove(field);

        assertThat(namesParent(payload)).isFalse();
    }

    @ParameterizedTest
    @CsvSource({
        "note.mergerequest.create,merge_request,id",
        "note.mergerequest.create,merge_request,target_project_id",
        "note.issue.create,issue,id",
        "note.issue.create,issue,project_id",
        "note.mergerequest.create,object_attributes,noteable_id",
        "note.mergerequest.create,object_attributes,project_id",
        "note.mergerequest.create,project,id"
    })
    void shouldRefuseIdentifiersThatContradictEachOther(String fixture, String object, String field)
            throws IOException {
        var payload = payload(fixture);
        ((ObjectNode) payload.get(object)).put(field, 999999L);

        assertThat(namesParent(payload)).isFalse();
    }

    @Test
    void shouldRefuseANoteWithTwoParents() throws IOException {
        var payload = payload("note.mergerequest.create");
        payload.set("issue", payload("note.issue.create").get("issue"));

        assertThat(namesParent(payload)).isFalse();
    }

    private boolean namesParent(ObjectNode payload) {
        return event(payload).namesParentIn(PROJECT);
    }

    private GitLabNoteEventDTO event(ObjectNode payload) {
        return mapper.treeToValue(payload, GitLabNoteEventDTO.class);
    }

    private ObjectNode payload(String fixture) throws IOException {
        return (ObjectNode)
                mapper.readTree(new ClassPathResource("gitlab/" + fixture + ".json").getContentAsByteArray());
    }
}
