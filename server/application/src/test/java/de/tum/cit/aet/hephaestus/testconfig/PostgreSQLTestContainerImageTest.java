package de.tum.cit.aet.hephaestus.testconfig;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.utility.DockerImageName;

@Tag("unit")
class PostgreSQLTestContainerImageTest {

    private final List<String> builds = new ArrayList<>();

    private String build() {
        builds.add("built");
        return "localhost/testcontainers/postgres:built";
    }

    @Test
    void shouldUseTheResolvedImageWhenItIsLocal() {
        String image = PostgreSQLTestContainer.image(
                "heph-postgres-test:6b29ad22b484", Function.identity(), name -> true, this::build);

        assertThat(image).isEqualTo("heph-postgres-test:6b29ad22b484");
        assertThat(builds).isEmpty();
    }

    @Test
    void shouldPassTheOriginalTagToTestcontainersWhenTheMirrorIsLocal() {
        String tag = "heph-postgres-test:slot";
        String mirror = "mirror.example/" + tag;
        String image = PostgreSQLTestContainer.image(
                tag, name -> name.withRegistry("mirror.example"), mirror::equals, this::build);

        assertThat(image).isEqualTo(tag);
        assertThat(builds).isEmpty();
    }

    @Test
    void shouldBuildWhenOnlyTheOriginalTagExistsAndThePostgresMirrorIsMissing() {
        String tag = "heph-postgres-test:slot";
        var mirror = DockerImageName.parse("mirror.example/" + tag);
        List<String> inspected = new ArrayList<>();

        String image = PostgreSQLTestContainer.image(
                tag,
                name -> name.isCompatibleWith(DockerImageName.parse("postgres")) ? mirror : name,
                name -> {
                    inspected.add(name);
                    return tag.equals(name);
                },
                this::build);

        assertThat(inspected).containsExactly("mirror.example/" + tag);
        assertThat(image).isEqualTo("localhost/testcontainers/postgres:built");
        assertThat(builds).hasSize(1);
    }

    @Test
    void shouldBuildTheDockerfileWhenTheResolvedImageIsNotLocal() {
        List<String> looked = new ArrayList<>();

        String image = PostgreSQLTestContainer.image(
                "heph-postgres-test:6b29ad22b484",
                Function.identity(),
                name -> {
                    looked.add(name);
                    return false;
                },
                this::build);

        assertThat(looked).containsExactly("heph-postgres-test:6b29ad22b484");
        assertThat(image).isEqualTo("localhost/testcontainers/postgres:built");
        assertThat(builds).hasSize(1);
    }

    @Test
    void shouldBuildTheDockerfileWithoutLookingWhenNoImageIsResolved() {
        String image = PostgreSQLTestContainer.image(
                "",
                Function.identity(),
                name -> {
                    throw new AssertionError("no lookup without a resolved image");
                },
                this::build);

        assertThat(image).isEqualTo("localhost/testcontainers/postgres:built");
        assertThat(builds).hasSize(1);
    }
}
