package de.tum.cit.aet.hephaestus.platform.persistence;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.transaction.autoconfigure.TransactionManagerCustomizers;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;

/** Replaces Boot's JPA transaction manager with {@link EndedSessionTransactionManager}, customized the same way. */
@Configuration(proxyBeanMethods = false)
class TransactionManagerConfiguration {

    @Bean
    PlatformTransactionManager transactionManager(ObjectProvider<TransactionManagerCustomizers> customizers) {
        var transactionManager = new EndedSessionTransactionManager();
        // By default a scope without a transaction (NEVER, SUPPORTS, NOT_SUPPORTED) shares one session, and the session
        // keeps the connection of its first read until the scope ends. Each transaction inside such a scope then needs
        // a
        // second connection, so requests that each hold one can wait for each other until the pool gives up.
        transactionManager.setTransactionSynchronization(
                AbstractPlatformTransactionManager.SYNCHRONIZATION_ON_ACTUAL_TRANSACTION);
        customizers.ifAvailable(each -> each.customize(transactionManager));
        return transactionManager;
    }
}
