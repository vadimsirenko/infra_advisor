package com.infraadvisor.util;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Запуск кода после успешного коммита текущей транзакции (или сразу, если транзакции нет).
 *
 * <p>Нужен, например, при импорте CSV в одной длинной транзакции: JDBC в {@code initForVirtualMachine}
 * должен видеть уже зафиксированную строку {@code virtual_machine}, иначе цели сбора и конфиги метрик
 * могут не создаться.
 */
public final class AfterCommit {

    private static final Logger log = LoggerFactory.getLogger(AfterCommit.class);

    private AfterCommit() {}

    public static void run(Runnable task) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            task.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        try {
                            task.run();
                        } catch (RuntimeException ex) {
                            log.error(
                                    "Ошибка в задаче после коммита (collect_target / конфиги метрик могут не создаться)",
                                    ex);
                        }
                    }
                });
    }
}
