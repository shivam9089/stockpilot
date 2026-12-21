package com.stockpilot.common.mail;

import java.util.List;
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
        send(to, subject, text, List.of());
    }

    public void send(String to, String subject, String text, List<Mailer.Attachment> attachments) {
        Runnable job = () -> {
            try {
                mailer.send(to, subject, text, attachments);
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
