package com.invox.notification.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Data
@ConfigurationProperties(prefix = "invox.mail")
public class MailProperties {

    private boolean enabled = false;
    private String from = "no-reply@invox.local";
    private int workerConcurrency = 2;
    private int maxPerTenant = 2;
    private int batchSize = 10;
    private long leaseSeconds = 60;
    private long baseBackoffSeconds = 5;
    private long maxBackoffSeconds = 300;
    private int maxAttempts = 3;
    private long pollIntervalMs = 2000;
    private long reclaimIntervalMs = 15000;
    private boolean schedulingEnabled = true;
}
