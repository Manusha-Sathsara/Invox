package com.invox.tenant.service;

import com.invox.security.WorkspaceRole;
import com.invox.tenant.config.MailProperties;
import jakarta.mail.BodyPart;
import jakarta.mail.Multipart;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;

import java.time.Instant;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InvitationMailServiceTest {

    @Test
    @SuppressWarnings("unchecked")
    void skipsSendingWhenDisabled() {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(mailSender);

        MailProperties properties = new MailProperties();
        properties.setEnabled(false);

        InvitationMailService service = new InvitationMailService(provider, properties);
        assertThatCode(() -> service.sendInvitation(
                "bob@acme.test",
                "Acme",
                WorkspaceRole.VIEWER,
                "http://localhost:5173/invitations/accept?token=abc",
                Instant.now().plusSeconds(3600)
        )).doesNotThrowAnyException();

        verify(mailSender, never()).send(any(MimeMessage.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void swallowsSmtpFailureSoInvitationNeverRollsBack() {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        when(mailSender.createMimeMessage()).thenReturn(new MimeMessage(Session.getInstance(new Properties())));
        doThrow(new MailSendException("SMTP down")).when(mailSender).send(any(MimeMessage.class));

        ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(mailSender);

        MailProperties properties = new MailProperties();
        properties.setEnabled(true);
        properties.setFrom("no-reply@invox.local");

        InvitationMailService service = new InvitationMailService(provider, properties);
        assertThatCode(() -> service.sendInvitation(
                "bob@acme.test",
                "Acme <Corp>",
                WorkspaceRole.ACCOUNTANT,
                "http://localhost:5173/invitations/accept?token=abc",
                Instant.now().plusSeconds(3600)
        )).doesNotThrowAnyException();

        verify(mailSender).send(any(MimeMessage.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void rendersBrandedInvoxMultipartTemplateAndEscapesHtml() throws Exception {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        when(mailSender.createMimeMessage()).thenReturn(new MimeMessage(Session.getInstance(new Properties())));

        ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(mailSender);

        MailProperties properties = new MailProperties();
        properties.setEnabled(true);
        properties.setFrom("sevalink.app@gmail.com");

        InvitationMailService service = new InvitationMailService(provider, properties);
        service.sendInvitation(
                "alice@acme.test",
                "Acme <script>Corp</script>",
                WorkspaceRole.ACCOUNTANT,
                "http://localhost:5173/invitations/accept?token=tok123",
                Instant.parse("2027-01-10T12:00:00Z")
        );

        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender).send(captor.capture());
        MimeMessage sent = captor.getValue();
        sent.saveChanges();
        assertThat(sent.getSubject()).isEqualTo("Invitation to join Acme <script>Corp</script> on Invox");
        assertThat(sent.getContent()).isInstanceOf(Multipart.class);
        Multipart multipart = (Multipart) sent.getContent();
        String plain = findPartContent(multipart, "text/plain");
        String html = findPartContent(multipart, "text/html");

        assertThat(plain).isNotNull().contains("Accept your invitation").contains("tok123");
        assertThat(html)
                .isNotNull()
                .contains("#0B0B0E")
                .contains("#FF6B00")
                .contains("TEAM INVITATION")
                .contains("Acme &lt;script&gt;Corp&lt;/script&gt;")
                .doesNotContain("<script>Corp</script>")
                .contains("Accountant")
                .contains("Accept Invitation")
                .contains("2027-01-10 12:00 UTC");
    }

    private static String findPartContent(Multipart multipart, String mimePrefix) throws Exception {
        for (int i = 0; i < multipart.getCount(); i++) {
            BodyPart part = multipart.getBodyPart(i);
            Object content = part.getContent();
            if (content instanceof Multipart nested) {
                String found = findPartContent(nested, mimePrefix);
                if (found != null) {
                    return found;
                }
            } else if (part.isMimeType(mimePrefix)) {
                return String.valueOf(content);
            }
        }
        return null;
    }
}
