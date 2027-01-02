package de.tum.cit.aet.hephaestus.context.connections.connection;

import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverter;
import io.swagger.v3.core.converter.ModelConverterContext;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.media.Discriminator;
import io.swagger.v3.oas.models.media.Schema;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JacksonModule;
import tools.jackson.databind.jsontype.NamedType;
import tools.jackson.databind.module.SimpleModule;

/** Reads and publishes {@link CreateConnectionRequest} as the union of the bodies that the providers register. */
@Configuration(proxyBeanMethods = false)
class ConnectionRequestConfiguration {

    @Bean
    JacksonModule connectionRequestModule(List<ConnectionRequestType> types) {
        var module = new SimpleModule("connection-requests");
        types.forEach(type ->
                module.registerSubtypes(new NamedType(type.body(), type.kind().name())));
        return module;
    }

    @Bean
    ModelConverter connectionRequestConverter(List<ConnectionRequestType> types) {
        return new UnionConverter(types.stream()
                .sorted(Comparator.comparing(ConnectionRequestType::kind))
                .toList());
    }

    /** Annotations cannot name the bodies here, because only an adapter depends on an adapter. */
    private record UnionConverter(List<ConnectionRequestType> types) implements ModelConverter {
        private static final String NAME = CreateConnectionRequest.class.getSimpleName();

        @Override
        public @Nullable Schema<?> resolve(
                AnnotatedType type, ModelConverterContext context, Iterator<ModelConverter> chain) {
            if (type.getType() != CreateConnectionRequest.class) {
                return chain.hasNext() ? chain.next().resolve(type, context, chain) : null;
            }
            var discriminator = new Discriminator().propertyName("kind");
            Schema<Object> union = new Schema<>();
            union.setDiscriminator(discriminator);
            for (ConnectionRequestType member : types) {
                String ref = context.resolve(new AnnotatedType(member.body()).resolveAsRef(true))
                        .get$ref();
                union.addOneOfItem(new Schema<>().$ref(ref));
                discriminator.mapping(member.kind().name(), ref);
            }
            context.defineModel(NAME, union);
            return new Schema<>().$ref(Components.COMPONENTS_SCHEMAS_REF + NAME);
        }
    }
}
