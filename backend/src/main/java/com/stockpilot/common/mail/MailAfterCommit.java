package com.stockpilot.common.mail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Sends email only once the surrounding transaction commits: no invite mail for an invite that
 * rolled back. A send failure is logged, never thrown (the data is already saved).
 * Week 6 replaces this with the transactional outbox, so mails survive a crash too.
 */
@Component
public class MailAfterCommit {

    private static final Logger log = LoggerFactory.getLogger(MailAfterCommit.class);

    private final Mailer mailer;

    public MailAfterCommit(Mailer mailer) {
        this.mailer = mailer;
    }

    public void send(String to, String subject, String text) {
        Runnable job = () -> {
            try {
                mailer.send(to, subject, text);
            } catch (RuntimeException e) {
                log.error("Email to {} failed: {}", to, e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    job.run();
                }
            });
        } else {
            job.run();
        }
    }
}
