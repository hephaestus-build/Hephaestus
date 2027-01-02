package de.tum.cit.aet.hephaestus.context.evidence;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.testconfig.ToolManifests;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.ClassPathBeanDefinitionScanner;
import org.springframework.core.type.filter.AssignableTypeFilter;

/** Load the same item descriptors as the application, independently of a workspace's active connections. */
public final class ReviewDescriptors {
    private static final ItemDescriptorRegistry ALL = load();

    private ReviewDescriptors() {}

    public static ItemDescriptorRegistry all() {
        return ALL;
    }

    private static ItemDescriptorRegistry load() {
        try (var context = new AnnotationConfigApplicationContext()) {
            var scanner = new ClassPathBeanDefinitionScanner(context, false);
            scanner.addIncludeFilter(new AssignableTypeFilter(ItemDescriptor.class));
            scanner.scan("de.tum.cit.aet.hephaestus.context");
            context.registerBean(IntegrationManifestRegistry.class, ToolManifests::all);
            context.register(ItemDescriptorRegistry.class);
            context.refresh();
            return context.getBean(ItemDescriptorRegistry.class);
        }
    }
}
