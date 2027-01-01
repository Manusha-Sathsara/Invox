package com.invox.customer_service.service.impl;

import com.invox.customer_service.dto.CustomerRequestDTO;
import com.invox.customer_service.dto.CustomerResponseDTO;
import com.invox.customer_service.entity.Customer;
import com.invox.customer_service.exception.ResourceNotFoundException;
import com.invox.customer_service.repository.CustomerRepository;
import com.invox.customer_service.service.CustomerService;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class CustomerServiceImpl implements CustomerService {

    private final CustomerRepository customerRepository;

    @Override
    @Transactional(readOnly = true)
    public Page<CustomerResponseDTO> getCustomers(String q, Boolean active, Pageable pageable) {
        String searchPattern = toLikePattern(q);
        Specification<Customer> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (active != null) {
                predicates.add(cb.equal(root.get("active"), active));
            }
            if (searchPattern != null) {
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("name")), searchPattern, '\\'),
                        cb.like(cb.lower(root.get("email")), searchPattern, '\\'),
                        cb.like(cb.lower(cb.coalesce(root.get("contactPerson"), "")), searchPattern, '\\')
                ));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
        return customerRepository.findAll(spec, pageable)
                .map(CustomerResponseDTO::from);
    }

    @Override
    @Transactional(readOnly = true)
    public CustomerResponseDTO getCustomerById(UUID id) {
        return CustomerResponseDTO.from(findCustomerOrThrow(id));
    }

    @Override
    @Transactional
    public CustomerResponseDTO createCustomer(CustomerRequestDTO request) {
        Customer customer = new Customer();
        applyFields(customer, request);
        customer.setActive(request.getActive() == null || request.getActive());

        Customer saved = customerRepository.saveAndFlush(customer);
        log.info("Created customer id={} for tenant={}", saved.getId(), saved.getTenantId());
        return CustomerResponseDTO.from(saved);
    }

    @Override
    @Transactional
    public CustomerResponseDTO updateCustomer(UUID id, CustomerRequestDTO request) {
        Customer customer = findCustomerOrThrow(id);
        if (request.getVersion() != null && !request.getVersion().equals(customer.getVersion())) {
            throw new ObjectOptimisticLockingFailureException(Customer.class, id);
        }

        applyFields(customer, request);
        if (request.getActive() != null) {
            customer.setActive(request.getActive());
        }

        Customer updated = customerRepository.saveAndFlush(customer);
        log.info("Updated customer id={} for tenant={} version={}", updated.getId(), updated.getTenantId(), updated.getVersion());
        return CustomerResponseDTO.from(updated);
    }

    @Override
    @Transactional
    public CustomerResponseDTO archiveCustomer(UUID id) {
        Customer customer = findCustomerOrThrow(id);
        if (customer.isActive()) {
            customer.setActive(false);
            customer = customerRepository.saveAndFlush(customer);
            log.info("Archived customer id={} for tenant={}", customer.getId(), customer.getTenantId());
        }
        return CustomerResponseDTO.from(customer);
    }

    @Override
    @Transactional
    public CustomerResponseDTO restoreCustomer(UUID id) {
        Customer customer = findCustomerOrThrow(id);
        if (!customer.isActive()) {
            customer.setActive(true);
            customer = customerRepository.saveAndFlush(customer);
            log.info("Restored customer id={} for tenant={}", customer.getId(), customer.getTenantId());
        }
        return CustomerResponseDTO.from(customer);
    }

    @Override
    @Transactional
    public void deleteCustomer(UUID id) {
        archiveCustomer(id);
    }

    private Customer findCustomerOrThrow(UUID id) {
        return customerRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Customer not found with ID: " + id));
    }

    private void applyFields(Customer customer, CustomerRequestDTO request) {
        customer.setName(request.getName().trim());
        customer.setEmail(request.getEmail().trim().toLowerCase(Locale.ROOT));
        customer.setPhone(trimToNull(request.getPhone()));
        customer.setContactPerson(trimToNull(request.getContactPerson()));
        customer.setCountry(trimToNull(request.getCountry()));
        customer.setAddressLine1(trimToNull(request.getAddressLine1()));
        customer.setAddressLine2(trimToNull(request.getAddressLine2()));
        customer.setCity(trimToNull(request.getCity()));
        customer.setState(trimToNull(request.getState()));
        customer.setPostalCode(trimToNull(request.getPostalCode()));
        customer.setTaxId(trimToNull(request.getTaxId()));
        customer.setNotes(trimToNull(request.getNotes()));
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String toLikePattern(String q) {
        if (q == null || q.isBlank()) {
            return null;
        }
        String escaped = q.trim().toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
        return "%" + escaped + "%";
    }
}
