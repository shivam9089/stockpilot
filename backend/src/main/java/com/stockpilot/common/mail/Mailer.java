package com.stockpilot.common.mail;

import java.util.List;

public interface Mailer {

    record Attachment(String fileName, String contentType, byte[] bytes) {}

    void send(String to, String subject, String text, List<Attachment> attachments);

    default void send(String to, String subject, String text) {
        send(to, subject, text, List.of());
    }
}
