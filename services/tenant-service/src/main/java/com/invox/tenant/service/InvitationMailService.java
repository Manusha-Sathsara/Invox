package com.invox.tenant.service;

import com.invox.security.WorkspaceRole;
import com.invox.tenant.config.MailProperties;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * Best-effort invitation email sender compatible with Mailpit and SMTP relays.
 * Mail delivery failures are logged and swallowed so invitation records are never rolled back.
 */
@Service
public class InvitationMailService {

    private static final Logger log = LoggerFactory.getLogger(InvitationMailService.class);
    private static final DateTimeFormatter EXPIRY_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    private final ObjectProvider<JavaMailSender> mailSenderProvider;
    private final MailProperties mailProperties;

    public InvitationMailService(ObjectProvider<JavaMailSender> mailSenderProvider, MailProperties mailProperties) {
        this.mailSenderProvider = mailSenderProvider;
        this.mailProperties = mailProperties;
    }

    public void sendInvitation(
            String toEmail,
            String workspaceName,
            WorkspaceRole role,
            String inviteUrl,
            Instant expiresAt
    ) {
        if (!mailProperties.isEnabled()) {
            log.debug("Mail delivery disabled; skipping invitation email for workspace '{}'", workspaceName);
            return;
        }
        JavaMailSender mailSender = mailSenderProvider.getIfAvailable();
        if (mailSender == null) {
            log.warn("Mail delivery enabled but no JavaMailSender bean is available; skipping invitation email");
            return;
        }
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, false, "UTF-8");
            helper.setFrom(mailProperties.getFrom());
            helper.setTo(toEmail);
            helper.setSubject("Invitation to join " + workspaceName + " on Invox");

            String escapedName = HtmlUtils.htmlEscape(workspaceName);
            String escapedUrl = HtmlUtils.htmlEscape(inviteUrl);
            String escapedExpiry = HtmlUtils.htmlEscape(EXPIRY_FORMAT.format(expiresAt));
            String escapedRole = HtmlUtils.htmlEscape(role.name());

            String html = "<div style=\"font-family:sans-serif;max-width:560px;margin:auto;padding:24px;\">"
                    + "<h2>Join " + escapedName + " on Invox</h2>"
                    + "<p>You have been invited as <strong>" + escapedRole + "</strong>.</p>"
                    + "<p><a href=\"" + escapedUrl + "\">Accept Invitation</a></p>"
                    + "<p style=\"color:#64748b;font-size:12px;\">This link expires on " + escapedExpiry + ".</p>"
                    + "</div>";

            helper.setText(html, true);
            mailSender.send(message);
            log.info("Invitation email sent for workspace '{}' to '{}'", workspaceName, toEmail);
        } catch (Exception ex) {
            log.warn(
                    "Failed to send invitation email for workspace '{}' to '{}': {}",
                    workspaceName,
                    toEmail,
                    ex.getMessage()
            );
        }
    }
}
