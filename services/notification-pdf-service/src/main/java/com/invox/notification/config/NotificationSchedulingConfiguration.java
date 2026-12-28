package com.invox.notification.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
@ConditionalOnExpression("${invox.pdf.scheduling-enabled:true} || ${invox.mail.scheduling-enabled:true}")
public class NotificationSchedulingConfiguration {
}
