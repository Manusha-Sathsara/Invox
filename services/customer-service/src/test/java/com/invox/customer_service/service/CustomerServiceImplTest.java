package com.invox.customer_service.service;

import com.invox.customer_service.dto.CustomerRequestDTO;
import com.invox.customer_service.dto.CustomerResponseDTO;
import com.invox.customer_service.entity.Customer;
import com.invox.customer_service.exception.ResourceNotFoundException;
import com.invox.customer_service.repository.CustomerRepository;
import com.invox.customer_service.service.impl.CustomerServiceImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CustomerServiceImplTest {

    @Mock
    private CustomerRepository customerRepository;

    @InjectMocks
    private CustomerServiceImpl customerService;

    @Test
    void testCreateCustomerNormalizesFields() {
        CustomerRequestDTO request = CustomerRequestDTO.builder()
                .name("  Acme Corp  ")
                .email("  BILLING@ACME.COM  ")
                .phone("  ")
                .country("USA")
                .city("New York")
                .build();

        UUID generatedId = UUID.randomUUID();
        when(customerRepository.saveAndFlush(any(Customer.class))).thenAnswer(invocation -> {
            Customer c = invocation.getArgument(0);
            ReflectionTestUtils.setField(c, "id", generatedId);
            return c;
        });

        CustomerResponseDTO response = customerService.createCustomer(request);

        assertNotNull(response);
        assertEquals(generatedId, response.getId());
        assertEquals("Acme Corp", response.getName());
        assertEquals("billing@acme.com", response.getEmail());
        assertNull(response.getPhone());
        assertTrue(response.isActive());
        verify(customerRepository, times(1)).saveAndFlush(any(Customer.class));
    }

    @Test
    void testGetCustomerById_NotFound() {
        UUID id = UUID.randomUUID();
        when(customerRepository.findById(id)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> customerService.getCustomerById(id));
    }

    @Test
    void testGetCustomersEscapesLikeWildcards() {
        Pageable pageable = PageRequest.of(0, 10);
        Customer customer = new Customer();
        ReflectionTestUtils.setField(customer, "id", UUID.randomUUID());
        customer.setName("100%_Acme\\Co");
        customer.setEmail("ops@acme.com");

        when(customerRepository.findAll(org.mockito.ArgumentMatchers.<Specification<Customer>>any(), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(customer), pageable, 1));

        Page<CustomerResponseDTO> result = customerService.getCustomers("100%_Acme\\Co", true, pageable);

        assertEquals(1, result.getTotalElements());
        assertEquals("%100\\%\\_acme\\\\co%", ReflectionTestUtils.invokeMethod(CustomerServiceImpl.class, "toLikePattern", "100%_Acme\\Co"));
        verify(customerRepository).findAll(org.mockito.ArgumentMatchers.<Specification<Customer>>any(), eq(pageable));
    }

    @Test
    void testUpdateCustomerRejectsStaleVersion() {
        UUID id = UUID.randomUUID();
        Customer customer = new Customer();
        ReflectionTestUtils.setField(customer, "id", id);
        ReflectionTestUtils.setField(customer, "version", 2L);
        customer.setName("Acme Corp");
        customer.setEmail("billing@acme.com");

        when(customerRepository.findById(id)).thenReturn(Optional.of(customer));

        CustomerRequestDTO request = CustomerRequestDTO.builder()
                .name("Acme Corp v3")
                .email("billing@acme.com")
                .version(1L)
                .build();

        assertThrows(ObjectOptimisticLockingFailureException.class,
                () -> customerService.updateCustomer(id, request));
        verify(customerRepository, never()).saveAndFlush(any());
    }

    @Test
    void testDeleteCustomerSoftArchives() {
        UUID id = UUID.randomUUID();
        Customer customer = new Customer();
        ReflectionTestUtils.setField(customer, "id", id);
        customer.setName("Acme Corp");
        customer.setEmail("billing@acme.com");
        customer.setActive(true);

        when(customerRepository.findById(id)).thenReturn(Optional.of(customer));
        when(customerRepository.saveAndFlush(customer)).thenReturn(customer);

        customerService.deleteCustomer(id);

        assertFalse(customer.isActive());
        verify(customerRepository, times(1)).saveAndFlush(customer);
        verify(customerRepository, never()).delete(any(Customer.class));
    }
}
