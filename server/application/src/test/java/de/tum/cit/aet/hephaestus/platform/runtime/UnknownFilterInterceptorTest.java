package de.tum.cit.aet.hephaestus.platform.runtime;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

class UnknownFilterInterceptorTest extends BaseUnitTest {
    private final MockMvc http = MockMvcBuilders.standaloneSetup(new Documents())
            .addInterceptors(new UnknownFilterInterceptor())
            .build();

    @Test
    void shouldAcceptEachFilterThatTheAddressDeclares() throws Exception {
        http.perform(get("/documents?collection=a&collection=b&q=export&cursor=1&size=5"))
                .andExpect(status().isOk());
        http.perform(get("/documents")).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"place=1", "collection=a&place=1", "Collection=a", "limit=5", "place"})
    void shouldRefuseAFilterThatTheAddressDoesNotDeclare(String query) {
        assertThatThrownBy(() -> http.perform(get("/documents?" + query)))
                .hasRootCauseInstanceOf(InvalidInputException.class);
    }

    record Filter(
            @Nullable List<String> collection, @Nullable String q) {}

    @RestController
    static class Documents {
        @GetMapping("/documents")
        String list(
                @ParameterObject Filter filter,
                @RequestParam(required = false) @Nullable String cursor,
                @RequestParam(name = "size", defaultValue = "50") int entries) {
            return filter + ", " + cursor + ", " + entries;
        }
    }
}
