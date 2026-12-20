package com.stockpilot.common.mail;

import com.stockpilot.common.security.AppProperties;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import java.util.List;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mail.MailPreparationException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

@Component
public class SmtpMailer implements Mailer {

    private final JavaMailSender sender;
    private final String from;

    public SmtpMailer(JavaMailSender sender, AppProperties props) {
        this.sender = sender;
        this.from = props.mail().from();
    }

    @Override
    public void send(String to, String subject, String text, List<Attachment> attachments) {
        try {
            MimeMessage msg = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(msg, !attachments.isEmpty(), "UTF-8");
            helper.setFrom(from);
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(text);
            for (Attachment a : attachments) {
                helper.addAttachment(a.fileName(), new ByteArrayResource(a.bytes()), a.contentType());
            }
            sender.send(msg);
        } catch (MessagingException e) {
            throw new MailPreparationException(e);
        }
    }
}
