package com.invox.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.Errors;
import org.springframework.validation.FieldError;
import org.springframework.validation.Validator;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.ServletWebRequest;

import java.lang.reflect.Method;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class GlobalProblemDetailAdviceTest {

    private final GlobalProblemDetailAdvice advice = new GlobalProblemDetailAdvice();
    private final OptimisticLockingProblemDetailAdvice optimisticAdvice = new OptimisticLockingProblemDetailAdvice();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new TestController())
                .setControllerAdvice(advice, optimisticAdvice)
                .addFilters(new CorrelationIdFilter())
                .build();
    }

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void handlesAccessDeniedAs403WithCorrelationId() {
        MDC.put(CorrelationIdFilter.MDC_KEY, "corr-403");

        ResponseEntity<ProblemDetail> response = advice.handleAccessDenied(new AccessDeniedException("secret rule"));

        assertProblem(response, HttpStatus.FORBIDDEN, "Access denied", "corr-403");
        assertThat(response.getBody().getDetail()).doesNotContain("secret rule");
    }

    @Test
    void handlesValidationFailureAs400WithFieldErrorMap() throws Exception {
        MDC.put(CorrelationIdFilter.MDC_KEY, "corr-400-val");
        BeanPropertyBindingResult bindingResult = new BeanPropertyBindingResult(new Object(), "invoice");
        bindingResult.addError(new FieldError("invoice", "currency", "must be ISO-4217"));
        bindingResult.addError(new FieldError("invoice", "amount", "must be positive"));
        Method method = GlobalProblemDetailAdviceTest.class.getDeclaredMethod("dummyTarget", String.class);
        MethodArgumentNotValidException ex = new MethodArgumentNotValidException(new MethodParameter(method, 0), bindingResult);

        ResponseEntity<Object> response = advice.handleMethodArgumentNotValid(
                ex,
                new HttpHeaders(),
                HttpStatus.BAD_REQUEST,
                new ServletWebRequest(new MockHttpServletRequest())
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(response.getBody()).isInstanceOf(ProblemDetail.class);
        ProblemDetail body = (ProblemDetail) response.getBody();
        assertThat(body.getStatus()).isEqualTo(400);
        assertThat(body.getTitle()).isEqualTo("Bad Request");
        assertThat(body.getDetail()).isEqualTo("Validation failed");
        assertThat(body.getProperties()).containsEntry(CorrelationIdFilter.MDC_KEY, "corr-400-val");
        @SuppressWarnings("unchecked")
        Map<String, String> errors = (Map<String, String>) body.getProperties().get("errors");
        assertThat(errors)
                .containsEntry("currency", "must be ISO-4217")
                .containsEntry("amount", "must be positive");
    }

    @Test
    void handlesIllegalArgumentAs400() {
        ResponseEntity<ProblemDetail> response = advice.handleIllegalArgument(new IllegalArgumentException("Bad currency"));

        assertProblem(response, HttpStatus.BAD_REQUEST, "Bad currency", null);
    }

    @Test
    void handlesOptimisticLockingFailureAs409() {
        MDC.put(CorrelationIdFilter.MDC_KEY, "corr-409");

        ResponseEntity<ProblemDetail> response = optimisticAdvice.handleOptimisticLocking(
                new ObjectOptimisticLockingFailureException("Invoice", "inv-1")
        );

        assertProblem(response, HttpStatus.CONFLICT, "The resource was modified concurrently. Please retry.", "corr-409");
    }

    @Test
    void handlesUnexpectedExceptionAs500WithoutLeakingDetails() {
        MDC.put(CorrelationIdFilter.MDC_KEY, "corr-500");

        ResponseEntity<ProblemDetail> response = advice.handleUnexpected(
                new RuntimeException("SELECT * FROM secrets WHERE password = 'xyz'")
        );

        assertProblem(response, HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred", "corr-500");
        assertThat(response.getBody().getDetail()).doesNotContain("SELECT").doesNotContain("secrets");
    }

    @Test
    void mockMvcMalformedJsonReturns400ProblemJsonWithCorrelationId() throws Exception {
        mockMvc.perform(post("/invoices")
                        .header(CorrelationIdFilter.HEADER, "corr-bad-json")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not-valid-json"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(CorrelationIdFilter.HEADER, "corr-bad-json"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.correlationId").value("corr-bad-json"));
    }

    @Test
    void mockMvcWrongHttpMethodReturns405ProblemJsonWithCorrelationId() throws Exception {
        mockMvc.perform(get("/invoices")
                        .header(CorrelationIdFilter.HEADER, "corr-405"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(CorrelationIdFilter.HEADER, "corr-405"))
                .andExpect(jsonPath("$.status").value(405))
                .andExpect(jsonPath("$.correlationId").value("corr-405"));
    }

    @Test
    void mockMvcValidationFailureReturns400WithErrorsMapAndCorrelationId() throws Exception {
        mockMvc.perform(post("/invoices")
                        .header(CorrelationIdFilter.HEADER, "corr-mvc-val")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currency\":\"\",\"amount\":-5}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(CorrelationIdFilter.HEADER, "corr-mvc-val"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").value("Validation failed"))
                .andExpect(jsonPath("$.correlationId").value("corr-mvc-val"))
                .andExpect(jsonPath("$.errors.currency").value("must be ISO-4217"))
                .andExpect(jsonPath("$.errors.amount").value("must be positive"));
    }

    @Test
    void mockMvcOptimisticLockingBeatsCatchAllAndReturns409() throws Exception {
        mockMvc.perform(get("/conflict")
                        .header(CorrelationIdFilter.HEADER, "corr-mvc-409"))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(CorrelationIdFilter.HEADER, "corr-mvc-409"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.detail").value("The resource was modified concurrently. Please retry."))
                .andExpect(jsonPath("$.correlationId").value("corr-mvc-409"));
    }

    @Test
    void mockMvcUnexpectedExceptionReturns500GenericWithoutLeak() throws Exception {
        String body = mockMvc.perform(get("/boom")
                        .header(CorrelationIdFilter.HEADER, "corr-mvc-500"))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(CorrelationIdFilter.HEADER, "corr-mvc-500"))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.detail").value("An unexpected error occurred"))
                .andExpect(jsonPath("$.correlationId").value("corr-mvc-500"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(body)
                .doesNotContain("SELECT")
                .doesNotContain("password")
                .doesNotContain("RuntimeException")
                .doesNotContain("at com.invox");
    }

    private void assertProblem(
            ResponseEntity<ProblemDetail> response,
            HttpStatus expectedStatus,
            String expectedDetail,
            String expectedCorrelationId
    ) {
        assertThat(response.getStatusCode()).isEqualTo(expectedStatus);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        ProblemDetail body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getStatus()).isEqualTo(expectedStatus.value());
        assertThat(body.getTitle()).isEqualTo(expectedStatus.getReasonPhrase());
        assertThat(body.getDetail()).isEqualTo(expectedDetail);
        if (expectedCorrelationId != null) {
            assertThat(body.getProperties()).containsEntry(CorrelationIdFilter.MDC_KEY, expectedCorrelationId);
        } else {
            assertThat(body.getProperties()).isNullOrEmpty();
        }
    }

    @SuppressWarnings("unused")
    private void dummyTarget(String value) {
    }

    record SampleInvoiceRequest(String currency, Integer amount) {
    }

    @RestController
    static class TestController {

        @InitBinder("sampleInvoiceRequest")
        void initBinder(WebDataBinder binder) {
            binder.addValidators(new Validator() {
                @Override
                public boolean supports(Class<?> clazz) {
                    return SampleInvoiceRequest.class.isAssignableFrom(clazz);
                }

                @Override
                public void validate(Object target, Errors errors) {
                    SampleInvoiceRequest req = (SampleInvoiceRequest) target;
                    if (req.currency() == null || req.currency().isBlank()) {
                        errors.rejectValue("currency", "currency.invalid", "must be ISO-4217");
                    }
                    if (req.amount() == null || req.amount() <= 0) {
                        errors.rejectValue("amount", "amount.invalid", "must be positive");
                    }
                }
            });
        }

        @PostMapping("/invoices")
        void createInvoice(@Validated @RequestBody SampleInvoiceRequest request) {
        }

        @GetMapping("/conflict")
        void conflict() {
            throw new ObjectOptimisticLockingFailureException("Invoice", "inv-1");
        }

        @GetMapping("/boom")
        void boom() {
            throw new RuntimeException("SELECT * FROM secrets WHERE password = 'xyz'");
        }
    }
}
