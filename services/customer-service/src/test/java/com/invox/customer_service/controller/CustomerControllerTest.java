package com.invox.customer_service.controller;

import com.invox.customer_service.dto.CustomerRequestDTO;
import com.invox.customer_service.dto.CustomerResponseDTO;
import com.invox.customer_service.service.CustomerService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CustomerControllerTest {

    @Mock
    private CustomerService customerService;

    @InjectMocks
    private CustomerController customerController;

    @Test
    void testGetCustomers() {
        Pageable pageable = PageRequest.of(0, 20);
        CustomerResponseDTO response = CustomerResponseDTO.builder()
                .id(UUID.randomUUID())
                .name("Acme Corp")
                .email("info@acme.com")
                .active(true)
                .build();

        when(customerService.getCustomers("acme", true, pageable))
                .thenReturn(new PageImpl<>(List.of(response), pageable, 1));

        ResponseEntity<Page<CustomerResponseDTO>> result = customerController.getCustomers("acme", true, pageable);

        assertEquals(HttpStatus.OK, result.getStatusCode());
        assertNotNull(result.getBody());
        assertEquals(1, result.getBody().getTotalElements());
        assertEquals("Acme Corp", result.getBody().getContent().get(0).getName());
    }

    @Test
    void testGetCustomerById() {
        UUID id = UUID.randomUUID();
        CustomerResponseDTO response = CustomerResponseDTO.builder()
                .id(id)
                .name("Acme Corp")
                .email("info@acme.com")
                .build();

        when(customerService.getCustomerById(id)).thenReturn(response);

        ResponseEntity<CustomerResponseDTO> result = customerController.getCustomerById(id);

        assertEquals(HttpStatus.OK, result.getStatusCode());
        assertNotNull(result.getBody());
        assertEquals(id, result.getBody().getId());
    }

    @Test
    void testCreateCustomer() {
        MockHttpServletRequest httpRequest = new MockHttpServletRequest("POST", "/api/v1/customers");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(httpRequest));
        try {
            CustomerRequestDTO request = CustomerRequestDTO.builder()
                    .name("Acme Corp")
                    .email("info@acme.com")
                    .build();

            UUID id = UUID.randomUUID();
            CustomerResponseDTO response = CustomerResponseDTO.builder()
                    .id(id)
                    .name("Acme Corp")
                    .email("info@acme.com")
                    .build();

            when(customerService.createCustomer(request)).thenReturn(response);

            ResponseEntity<CustomerResponseDTO> result = customerController.createCustomer(request);

            assertEquals(HttpStatus.CREATED, result.getStatusCode());
            assertNotNull(result.getHeaders().getLocation());
            assertTrue(result.getHeaders().getLocation().toString().endsWith("/api/v1/customers/" + id));
            assertNotNull(result.getBody());
            assertEquals(id, result.getBody().getId());
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
    }

    @Test
    void testUpdateCustomer() {
        UUID id = UUID.randomUUID();
        CustomerRequestDTO request = CustomerRequestDTO.builder()
                .name("Acme Corp Updated")
                .email("info@acme.com")
                .build();

        CustomerResponseDTO response = CustomerResponseDTO.builder()
                .id(id)
                .name("Acme Corp Updated")
                .email("info@acme.com")
                .build();

        when(customerService.updateCustomer(id, request)).thenReturn(response);

        ResponseEntity<CustomerResponseDTO> result = customerController.updateCustomer(id, request);

        assertEquals(HttpStatus.OK, result.getStatusCode());
        assertNotNull(result.getBody());
        assertEquals("Acme Corp Updated", result.getBody().getName());
    }

    @Test
    void testArchiveAndRestoreCustomer() {
        UUID id = UUID.randomUUID();
        when(customerService.archiveCustomer(id)).thenReturn(
                CustomerResponseDTO.builder().id(id).active(false).build());
        when(customerService.restoreCustomer(id)).thenReturn(
                CustomerResponseDTO.builder().id(id).active(true).build());

        ResponseEntity<CustomerResponseDTO> archived = customerController.archiveCustomer(id);
        ResponseEntity<CustomerResponseDTO> restored = customerController.restoreCustomer(id);

        assertEquals(HttpStatus.OK, archived.getStatusCode());
        assertFalse(archived.getBody().isActive());
        assertEquals(HttpStatus.OK, restored.getStatusCode());
        assertTrue(restored.getBody().isActive());
    }

    @Test
    void testDeleteCustomer() {
        UUID id = UUID.randomUUID();
        doNothing().when(customerService).deleteCustomer(id);

        ResponseEntity<Void> result = customerController.deleteCustomer(id);

        assertEquals(HttpStatus.NO_CONTENT, result.getStatusCode());
        verify(customerService, times(1)).deleteCustomer(id);
    }
}
