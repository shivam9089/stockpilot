package com.stockpilot.support;

import com.stockpilot.common.mail.Mailer;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Replaces SMTP in tests; lets tests read the links we email. */
public class CapturingMailer implements Mailer {

    public record Mail(String to, String subject, String text, List<Attachment> attachments) {}

    private final List<Mail> sent = new CopyOnWriteArrayList<>();

    @Override
    public void send(String to, String subject, String text, List<Attachment> attachments) {
        sent.add(new Mail(to, subject, text, attachments));
    }

    public List<Mail> to(String email) {
        return sent.stream().filter(m -> m.to().equalsIgnoreCase(email)).toList();
    }

    /** Token from the last emailed link like ".../accept-invite#token=XYZ". */
    public String lastTokenFor(String email) {
        List<Mail> mails = to(email);
        if (mails.isEmpty()) throw new AssertionError("No mail sent to " + email);
        Matcher m = Pattern.compile("#token=([A-Za-z0-9_-]+)").matcher(mails.getLast().text());
        if (!m.find()) throw new AssertionError("No token link in mail to " + email);
        return m.group(1);
    }
}
