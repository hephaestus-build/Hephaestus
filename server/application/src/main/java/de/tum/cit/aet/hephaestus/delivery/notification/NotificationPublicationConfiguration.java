package de.tum.cit.aet.hephaestus.delivery.notification;

import de.tum.cit.aet.hephaestus.platform.events.EventPublicationStore;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.aopalliance.intercept.MethodInterceptor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.modulith.events.core.EventPublicationRepository;
import org.springframework.modulith.events.core.EventPublicationRepository.FailedCriteria;
import org.springframework.modulith.events.core.EventSerializer;
import org.springframework.modulith.events.core.PublicationTargetIdentifier;
import org.springframework.modulith.events.core.TargetEventPublication;
import org.springframework.util.ClassUtils;
import org.springframework.util.function.SingletonSupplier;

/**
 * Modulith owns delivery. Only the selection of failed publications differs: least recently retried first, so no failing
 * batch takes every pass, and without the exhausted ones ({@link NotificationRedeliveryJob#MAX_ATTEMPTS}). A row whose
 * event this release cannot read, because an upgrade removed or changed its type, spends an attempt before Modulith
 * marks it as resubmitted: Modulith reads the event only after that mark, and its stale-row check skips an unknown type,
 * so the row would keep an in-flight place for ever. It spends one attempt and not all of them, because a server of
 * another release, in a rolling upgrade or after a rollback, can still read it.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnServerRole
public class NotificationPublicationConfiguration {

    private static final Logger log = LoggerFactory.getLogger(NotificationPublicationConfiguration.class);

    @Bean
    static BeanPostProcessor fairNotificationRetries(
            ObjectProvider<EventPublicationStore> store, ObjectProvider<EventSerializer> serializer) {
        return new FairRetryPostProcessor(store, serializer);
    }

    private record FairRetryPostProcessor(
            ObjectProvider<EventPublicationStore> store, ObjectProvider<EventSerializer> serializer)
            implements BeanPostProcessor {
        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
            if (!(bean instanceof EventPublicationRepository)) return bean;
            var proxy = new ProxyFactory(bean);
            proxy.addAdvice((MethodInterceptor) invocation -> {
                if (!invocation.getMethod().getName().equals("findFailedPublications")) {
                    return invocation.proceed();
                }
                return findFailed(store.getObject(), serializer.getObject(), (FailedCriteria)
                        Objects.requireNonNull(invocation.getArguments()[0]));
            });
            return proxy.getProxy();
        }
    }

    private static List<TargetEventPublication> findFailed(
            EventPublicationStore store, EventSerializer serializer, FailedCriteria criteria) {
        // The backoff counts from the last attempt, before the batch limit: Modulith's minimum age counts from the
        // publication, so servers that take turns would otherwise retry a row every few minutes.
        while (true) {
            var due = store.failedDueForRetry(
                    NotificationRedeliveryJob.MAX_ATTEMPTS,
                    NotificationRedeliveryJob.FIRST_BACKOFF,
                    NotificationRedeliveryJob.MAX_BACKOFF,
                    criteria.getPublicationDateReference(),
                    criteria.getMaxItemsToRead());
            var readable = new ArrayList<TargetEventPublication>();
            for (var row : due) {
                var publication = new FailedPublication(row, serializer);
                if (isReadable(publication, row)) readable.add(publication);
                else store.spendAttempt(row.id(), row.completionAttempts());
            }
            // The unreadable rows wait for their backoff now, so the next read fills their places with later work.
            if (readable.size() == due.size()) return readable;
        }
    }

    private static boolean isReadable(FailedPublication publication, EventPublicationStore.StoredPublication row) {
        try {
            publication.getEvent();
            return true;
        } catch (RuntimeException unreadable) {
            // The class only: a parser's message can quote the stored event.
            log.atError()
                    .addKeyValue("event.name", "event.publication.unreadable")
                    .addKeyValue("event.publication.id", row.id())
                    .addKeyValue("event.publication.type", row.eventType())
                    .addKeyValue("event.publication.listener", row.listenerId())
                    .addKeyValue("error.type", unreadable.getClass().getName())
                    .log("This release cannot read a stored event, so this attempt did not do its work");
            return false;
        }
    }

    private static final class FailedPublication implements TargetEventPublication {
        private final UUID identifier;
        private final Instant publicationDate;
        private final PublicationTargetIdentifier target;
        private final Supplier<Object> event;
        private final @Nullable Instant lastResubmissionDate;
        private final int completionAttempts;
        private @Nullable Instant completionDate;
        private Status status;

        FailedPublication(EventPublicationStore.StoredPublication row, EventSerializer serializer) {
            identifier = row.id();
            publicationDate = row.publicationDate();
            target = PublicationTargetIdentifier.of(row.listenerId());
            event = SingletonSupplier.of(() -> serializer.deserialize(
                    row.serializedEvent(),
                    ClassUtils.resolveClassName(
                            row.eventType(), NotificationPublicationConfiguration.class.getClassLoader())));
            lastResubmissionDate = row.lastResubmissionDate();
            completionAttempts = row.completionAttempts();
            completionDate = row.completionDate();
            String storedStatus = row.status();
            status = storedStatus != null
                    ? Status.valueOf(storedStatus)
                    : completionDate == null ? Status.PROCESSING : Status.COMPLETED;
        }

        @Override
        public UUID getIdentifier() {
            return identifier;
        }

        @Override
        public Object getEvent() {
            return event.get();
        }

        @Override
        public Instant getPublicationDate() {
            return publicationDate;
        }

        @Override
        public Optional<Instant> getCompletionDate() {
            return Optional.ofNullable(completionDate);
        }

        @Override
        public PublicationTargetIdentifier getTargetIdentifier() {
            return target;
        }

        @Override
        public void markCompleted(Instant instant) {
            completionDate = instant;
            status = Status.COMPLETED;
        }

        @Override
        public Status getStatus() {
            return status;
        }

        @Override
        public @Nullable Instant getLastResubmissionDate() {
            return lastResubmissionDate;
        }

        @Override
        public int getCompletionAttempts() {
            return completionAttempts;
        }
    }
}
