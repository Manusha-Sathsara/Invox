package com.invox.product.service;

import com.invox.product.dto.ProductRequest;
import com.invox.product.dto.ProductResponse;
import com.invox.product.entity.Product;
import com.invox.product.exception.DuplicateSkuException;
import com.invox.product.exception.ResourceNotFoundException;
import com.invox.product.repository.ProductRepository;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class ProductService {

    private static final String DEFAULT_UNIT = "unit";
    private static final BigDecimal DEFAULT_TAX_RATE = new BigDecimal("0.00");

    private final ProductRepository productRepository;

    @Transactional(readOnly = true)
    public Page<ProductResponse> getProducts(String q, Boolean active, Pageable pageable) {
        Specification<Product> spec = buildSearchSpecification(q, active);
        return productRepository.findAll(spec, pageable).map(ProductResponse::from);
    }

    @Transactional(readOnly = true)
    public ProductResponse getProductById(UUID id) {
        return ProductResponse.from(findProductOrThrow(id));
    }

    @Transactional
    public ProductResponse createProduct(ProductRequest request) {
        String normalizedSku = normalizeSku(request.getSku());
        if (normalizedSku != null && productRepository.existsBySku(normalizedSku)) {
            throw new DuplicateSkuException(normalizedSku);
        }

        Product product = new Product();
        product.setSku(normalizedSku);
        product.setName(request.getName().trim());
        product.setDescription(trimToNull(request.getDescription()));
        product.setUnitPrice(scale2(request.getUnitPrice()));
        product.setUnit(defaultIfBlank(request.getUnit(), DEFAULT_UNIT));
        product.setTaxRate(scale2(request.getTaxRate() != null ? request.getTaxRate() : DEFAULT_TAX_RATE));
        product.setActive(request.getActive() == null || request.getActive());

        Product saved = productRepository.saveAndFlush(product);
        log.info("Created product id={} for tenant={}", saved.getId(), saved.getTenantId());
        return ProductResponse.from(saved);
    }

    @Transactional
    public ProductResponse updateProduct(UUID id, ProductRequest request) {
        Product product = findProductOrThrow(id);
        if (request.getVersion() != null && !request.getVersion().equals(product.getVersion())) {
            throw new ObjectOptimisticLockingFailureException(Product.class, id);
        }

        if (request.getSku() != null) {
            String normalizedSku = normalizeSku(request.getSku());
            if (normalizedSku != null
                    && !normalizedSku.equals(product.getSku())
                    && productRepository.existsBySkuAndIdNot(normalizedSku, id)) {
                throw new DuplicateSkuException(normalizedSku);
            }
            product.setSku(normalizedSku);
        }

        product.setName(request.getName().trim());
        product.setDescription(trimToNull(request.getDescription()));
        product.setUnitPrice(scale2(request.getUnitPrice()));
        if (request.getUnit() != null) {
            product.setUnit(defaultIfBlank(request.getUnit(), DEFAULT_UNIT));
        }
        if (request.getTaxRate() != null) {
            product.setTaxRate(scale2(request.getTaxRate()));
        }
        if (request.getActive() != null) {
            product.setActive(request.getActive());
        }

        Product updated = productRepository.saveAndFlush(product);
        log.info("Updated product id={} for tenant={} version={}", updated.getId(), updated.getTenantId(), updated.getVersion());
        return ProductResponse.from(updated);
    }

    @Transactional
    public ProductResponse archiveProduct(UUID id) {
        Product product = findProductOrThrow(id);
        if (product.isActive()) {
            product.setActive(false);
            product = productRepository.saveAndFlush(product);
            log.info("Archived product id={} for tenant={}", product.getId(), product.getTenantId());
        }
        return ProductResponse.from(product);
    }

    @Transactional
    public ProductResponse restoreProduct(UUID id) {
        Product product = findProductOrThrow(id);
        if (!product.isActive()) {
            product.setActive(true);
            product = productRepository.saveAndFlush(product);
            log.info("Restored product id={} for tenant={}", product.getId(), product.getTenantId());
        }
        return ProductResponse.from(product);
    }

    @Transactional
    public void deleteProduct(UUID id) {
        archiveProduct(id);
    }

    private Product findProductOrThrow(UUID id) {
        return productRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Product not found with ID: " + id));
    }

    private static Specification<Product> buildSearchSpecification(String q, Boolean active) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (active != null) {
                predicates.add(cb.equal(root.get("active"), active));
            }
            String pattern = toLikePattern(q);
            if (pattern != null) {
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("name")), pattern, '\\'),
                        cb.like(cb.lower(cb.coalesce(root.get("sku"), "")), pattern, '\\'),
                        cb.like(cb.lower(cb.coalesce(root.get("description"), "")), pattern, '\\')
                ));
            }
            return predicates.isEmpty() ? cb.conjunction() : cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    private static String normalizeSku(String sku) {
        String trimmed = trimToNull(sku);
        return trimmed != null ? trimmed.toUpperCase(Locale.ROOT) : null;
    }

    private static String defaultIfBlank(String value, String fallback) {
        String trimmed = trimToNull(value);
        return trimmed != null ? trimmed : fallback;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static BigDecimal scale2(BigDecimal value) {
        return value.setScale(2, RoundingMode.UNNECESSARY);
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
