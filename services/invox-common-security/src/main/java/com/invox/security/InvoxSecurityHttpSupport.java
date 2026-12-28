package com.invox.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Shared HTTP utilities for Invox servlet security filters and handlers.
 */
final class InvoxSecurityHttpSupport {

    private InvoxSecurityHttpSupport() {
    }

    static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    static String resolvePath(HttpServletRequest request) {
        String servletPath = request.getServletPath();
        if (hasText(servletPath)) {
            String pathInfo = request.getPathInfo();
            if (hasText(pathInfo)) {
                if (servletPath.endsWith("/") && pathInfo.startsWith("/")) {
                    return servletPath + pathInfo.substring(1);
                }
                if (!servletPath.endsWith("/") && !pathInfo.startsWith("/")) {
                    return servletPath + "/" + pathInfo;
                }
                return servletPath + pathInfo;
            }
            return servletPath;
        }
        String requestUri = request.getRequestURI();
        if (!hasText(requestUri)) {
            return "/";
        }
        String contextPath = request.getContextPath();
        if (hasText(contextPath) && requestUri.startsWith(contextPath)) {
            String stripped = requestUri.substring(contextPath.length());
            return stripped.isEmpty() ? "/" : stripped;
        }
        return requestUri;
    }

    static void writeProblem(
            ObjectMapper objectMapper,
            HttpServletResponse response,
            HttpStatus status,
            String detail,
            String path
    ) throws IOException {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(status.getReasonPhrase());
        if (hasText(path)) {
            try {
                problem.setInstance(URI.create(path));
            } catch (IllegalArgumentException ignored) {
                // Skip setting instance if the raw request path is not a valid URI.
            }
        }

        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        if (hasText(correlationId)) {
            problem.setProperty(CorrelationIdFilter.MDC_KEY, correlationId);
        }

        // Flatten to an RFC 7807 map so output stays flat even with a plain ObjectMapper lacking ProblemDetailJacksonMixin.
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", problem.getType().toString());
        payload.put("title", problem.getTitle());
        payload.put("status", problem.getStatus());
        payload.put("detail", problem.getDetail());
        if (problem.getInstance() != null) {
            payload.put("instance", problem.getInstance().toString());
        }
        if (problem.getProperties() != null) {
            payload.putAll(problem.getProperties());
        }

        byte[] body = objectMapper.writeValueAsBytes(payload);
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getOutputStream().write(body);
    }
}
