package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.FragmentMergingDocumentSource;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabGraphQlModel;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.graphql.support.DocumentSource;
import org.springframework.stereotype.Component;

/** The GraphQL documents for GitLab, also those that Delivery sends. */
@Component
public class GitLabGraphQlDocuments implements GitLabGraphQlModel {
    public static final String PIPELINE_TESTS = "graphql/gitlab/fragments/GitLabPipelineTests.graphql";

    private final FragmentMergingDocumentSource documents = new FragmentMergingDocumentSource(
            List.of(
                    new ClassPathResource("graphql/gitlab/operations/"),
                    new ClassPathResource("graphql/gitlab/fragments/")),
            List.of(".graphql", ".gql"),
            List.of(
                    new ClassPathResource("graphql/gitlab/fragments/GitLabUserFields.graphql"),
                    new ClassPathResource(PIPELINE_TESTS)));

    @Override
    public DocumentSource documents() {
        return documents;
    }
}
