package com.invox.tenant.service;

import com.invox.security.WorkspaceRole;
import com.invox.tenant.config.MailProperties;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;

import java.time.Instant;
import java.util.Properties;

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
}
