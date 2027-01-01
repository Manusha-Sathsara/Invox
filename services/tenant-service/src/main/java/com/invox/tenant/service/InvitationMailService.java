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
            MimeMessageHelper helper = new MimeMessageHelper(message, MimeMessageHelper.MULTIPART_MODE_RELATED, "UTF-8");
            helper.setFrom(mailProperties.getFrom());
            helper.setTo(toEmail);
            helper.setSubject("Invitation to join " + sanitizeHeaderValue(workspaceName) + " on Invox");

            String roleLabel = formatRoleLabel(role);
            String roleSummary = describeRole(role);
            String expiryText = EXPIRY_FORMAT.format(expiresAt);

            String plainText = "You have been invited to join " + workspaceName + " on Invox as " + roleLabel + ".\n\n"
                    + roleSummary + "\n\n"
                    + "Accept your invitation:\n" + inviteUrl + "\n\n"
                    + "This invitation expires on " + expiryText + ".\n"
                    + "If you were not expecting this email, you can safely ignore it.";

            String html = buildInvitationHtml(workspaceName, roleLabel, roleSummary, inviteUrl, expiryText);

            helper.setText(plainText, html);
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

    private static String buildInvitationHtml(
            String workspaceName,
            String roleLabel,
            String roleSummary,
            String inviteUrl,
            String expiryText
    ) {
        String escapedName = HtmlUtils.htmlEscape(workspaceName);
        String escapedRole = HtmlUtils.htmlEscape(roleLabel);
        String escapedSummary = HtmlUtils.htmlEscape(roleSummary);
        String escapedUrl = HtmlUtils.htmlEscape(inviteUrl);
        String escapedExpiry = HtmlUtils.htmlEscape(expiryText);

        return "<!DOCTYPE html>"
                + "<html lang=\"en\"><head><meta charset=\"UTF-8\"/>"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1.0\"/>"
                + "<title>Invox Workspace Invitation</title></head>"
                + "<body style=\"margin:0;padding:0;background-color:#F7F5F0;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif;color:#141413;-webkit-font-smoothing:antialiased;\">"
                + "<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"background-color:#F7F5F0;padding:36px 16px;\">"
                + "<tr><td align=\"center\">"
                + "<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"max-width:580px;background-color:#FFFFFF;border:1px solid #E6E1D7;border-radius:18px;overflow:hidden;box-shadow:0 16px 40px rgba(20,20,19,0.06);\">"
                // Obsidian Brand Header
                + "<tr><td style=\"background-color:#0B0B0E;padding:26px 32px;border-bottom:2px solid #FF6B00;\">"
                + "<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\"><tr>"
                + "<td style=\"font-size:22px;font-weight:700;letter-spacing:-0.03em;color:#F5F4F0;\">Invox<span style=\"color:#FF6B00;\">.</span></td>"
                + "<td align=\"right\"><span style=\"display:inline-block;padding:4px 10px;border-radius:999px;background-color:rgba(255,107,0,0.16);border:1px solid rgba(255,107,0,0.38);color:#FFB06B;font-size:10px;font-weight:600;letter-spacing:0.12em;\">TEAM INVITATION</span></td>"
                + "</tr></table></td></tr>"
                // Body Copy
                + "<tr><td style=\"padding:34px 32px 28px 32px;\">"
                + "<h1 style=\"margin:0 0 12px 0;font-size:24px;line-height:1.25;font-weight:600;letter-spacing:-0.025em;color:#141413;\">Join " + escapedName + " on Invox</h1>"
                + "<p style=\"margin:0 0 22px 0;font-size:15px;line-height:1.6;color:#4A4843;\">You've been invited to collaborate inside the <strong style=\"color:#141413;\">" + escapedName + "</strong> billing workspace.</p>"
                // Role Summary Panel
                + "<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"background-color:#FBF9F5;border:1px solid #EAE5DC;border-radius:12px;margin-bottom:26px;\">"
                + "<tr><td style=\"padding:16px 20px;\">"
                + "<div style=\"font-size:11px;font-weight:600;letter-spacing:0.08em;text-transform:uppercase;color:#78746D;margin-bottom:6px;\">Assigned Role</div>"
                + "<div style=\"margin-bottom:6px;\"><span style=\"display:inline-block;padding:4px 10px;border-radius:6px;background-color:#FFF1E6;border:1px solid #FFD6B8;color:#C84E06;font-size:12px;font-weight:600;\">" + escapedRole + "</span></div>"
                + "<div style=\"font-size:13px;line-height:1.5;color:#57534E;\">" + escapedSummary + "</div>"
                + "</td></tr></table>"
                // Primary CTA
                + "<table role=\"presentation\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"margin:0 0 24px 0;\">"
                + "<tr><td align=\"center\" bgcolor=\"#FF6B00\" style=\"border-radius:999px;\">"
                + "<a href=\"" + escapedUrl + "\" style=\"display:inline-block;padding:13px 28px;font-size:14px;font-weight:600;color:#FFFFFF;text-decoration:none;letter-spacing:-0.01em;\">Accept Invitation &rarr;</a>"
                + "</td></tr></table>"
                // Fallback URL Box
                + "<p style=\"margin:0 0 8px 0;font-size:12px;color:#78746D;\">Or copy and paste this link into your browser:</p>"
                + "<div style=\"padding:12px 14px;background-color:#F4F1EA;border:1px solid #E6E1D7;border-radius:8px;font-family:'SFMono-Regular',Consolas,'Liberation Mono',Menlo,monospace;font-size:12px;line-height:1.5;color:#3A3834;word-break:break-all;\">"
                + escapedUrl
                + "</div>"
                + "<p style=\"margin:18px 0 0 0;font-size:12px;color:#78746D;\">This single-use link expires on <strong style=\"color:#3A3834;\">" + escapedExpiry + "</strong>. Sign in or create your account using this email address to join.</p>"
                + "</td></tr>"
                // Footer
                + "<tr><td style=\"padding:18px 32px;background-color:#FAF8F3;border-top:1px solid #EDE9E0;font-size:12px;color:#8A857D;\">"
                + "Invox &middot; Modern B2B Invoicing for Teams &middot; If you weren't expecting this invitation, you can safely ignore this email."
                + "</td></tr>"
                + "</table></td></tr></table></body></html>";
    }

    private static String formatRoleLabel(WorkspaceRole role) {
        return switch (role) {
            case OWNER -> "Owner";
            case ADMIN -> "Admin";
            case ACCOUNTANT -> "Accountant";
            case VIEWER -> "Viewer";
        };
    }

    private static String describeRole(WorkspaceRole role) {
        return switch (role) {
            case OWNER -> "Full workspace control across billing settings, team roles, invoices, and payments.";
            case ADMIN -> "Manage business settings, invite team members, and handle invoices, customers, and payments.";
            case ACCOUNTANT -> "Create and issue invoices, manage customers and products, record payments, and export PDFs.";
            case VIEWER -> "Read-only access to workspace dashboards, invoices, payment records, and invoice PDFs.";
        };
    }

    private static String sanitizeHeaderValue(String raw) {
        return raw == null ? "" : raw.replaceAll("[\\r\\n]+", " ").trim();
    }
}
