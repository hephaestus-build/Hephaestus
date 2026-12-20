package de.tum.cit.aet.hephaestus.reviews.practices.spi;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.swagger.v3.oas.annotations.media.DiscriminatorMapping;
import io.swagger.v3.oas.annotations.media.Schema;

// The mapping names the values that Jackson writes: without it OpenAPI takes the schema names as the values.
@Schema(
        discriminatorProperty = "type",
        discriminatorMapping = {
            @DiscriminatorMapping(value = "introduced", schema = IntroducedBasis.class),
            @DiscriminatorMapping(value = "worsened", schema = WorsenedBasis.class),
            @DiscriminatorMapping(value = "duty", schema = DutyBasis.class),
            @DiscriminatorMapping(value = "state", schema = StateBasis.class)
        })
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
    @JsonSubTypes.Type(value = IntroducedBasis.class, name = "introduced"),
    @JsonSubTypes.Type(value = WorsenedBasis.class, name = "worsened"),
    @JsonSubTypes.Type(value = DutyBasis.class, name = "duty"),
    @JsonSubTypes.Type(value = StateBasis.class, name = "state")
})
public sealed interface ClaimBasis permits IntroducedBasis, WorsenedBasis, DutyBasis, StateBasis {
    /** Why the problem belongs to this work, in the reviewer's words. */
    String explanation();
}
