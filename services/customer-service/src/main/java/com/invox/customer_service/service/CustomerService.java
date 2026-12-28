package com.invox.customer_service.service;

import com.invox.customer_service.dto.CustomerRequestDTO;
import com.invox.customer_service.dto.CustomerResponseDTO;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.UUID;

public interface CustomerService {

    Page<CustomerResponseDTO> getCustomers(String q, Boolean active, Pageable pageable);

    CustomerResponseDTO getCustomerById(UUID id);

    CustomerResponseDTO createCustomer(CustomerRequestDTO request);

    CustomerResponseDTO updateCustomer(UUID id, CustomerRequestDTO request);

    CustomerResponseDTO archiveCustomer(UUID id);

    CustomerResponseDTO restoreCustomer(UUID id);

    void deleteCustomer(UUID id);
}
