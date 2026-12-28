package com.invox.product.service;

import com.invox.product.dto.ProductRequest;
import com.invox.product.dto.ProductResponse;
import com.invox.product.entity.Product;
import com.invox.product.exception.DuplicateSkuException;
import com.invox.product.exception.ResourceNotFoundException;
import com.invox.product.repository.ProductRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProductServiceTest {

    @Mock
    private ProductRepository productRepository;

    @InjectMocks
    private ProductService productService;

    @Test
    void testCreateProductNormalizesFieldsAndAppliesDefaults() {
        ProductRequest request = ProductRequest.builder()
                .sku("  abc-123  ")
                .name("  Cloud Hosting  ")
                .description("  ")
                .unitPrice(new BigDecimal("49.5"))
                .unit("  ")
                .build();

        UUID generatedId = UUID.randomUUID();
        when(productRepository.existsBySku("ABC-123")).thenReturn(false);
        when(productRepository.saveAndFlush(any(Product.class))).thenAnswer(invocation -> {
            Product p = invocation.getArgument(0);
            ReflectionTestUtils.setField(p, "id", generatedId);
            return p;
        });

        ProductResponse response = productService.createProduct(request);

        assertNotNull(response);
        assertEquals(generatedId, response.getId());
        assertEquals("ABC-123", response.getSku());
        assertEquals("Cloud Hosting", response.getName());
        assertNull(response.getDescription());
        assertEquals(new BigDecimal("49.50"), response.getUnitPrice());
        assertEquals("unit", response.getUnit());
        assertEquals(new BigDecimal("0.00"), response.getTaxRate());
        assertTrue(response.isActive());
        verify(productRepository, times(1)).saveAndFlush(any(Product.class));
    }

    @Test
    void testCreateProductBlankSkuNormalizesToNull() {
        ProductRequest request = ProductRequest.builder()
                .sku("   ")
                .name("Ad-hoc Labor")
                .unitPrice(new BigDecimal("100"))
                .build();

        when(productRepository.saveAndFlush(any(Product.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ProductResponse response = productService.createProduct(request);

        assertNull(response.getSku());
        assertEquals(new BigDecimal("100.00"), response.getUnitPrice());
        verify(productRepository, never()).existsBySku(any());
    }

    @Test
    void testCreateProductRejectsDuplicateSku() {
        ProductRequest request = ProductRequest.builder()
                .sku("svc-01")
                .name("Support Plan")
                .unitPrice(new BigDecimal("25.00"))
                .build();

        when(productRepository.existsBySku("SVC-01")).thenReturn(true);

        assertThrows(DuplicateSkuException.class, () -> productService.createProduct(request));
        verify(productRepository, never()).saveAndFlush(any());
    }

    @Test
    void testGetProductById_NotFound() {
        UUID id = UUID.randomUUID();
        when(productRepository.findById(id)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> productService.getProductById(id));
    }

    @Test
    void testUpdateProductRejectsStaleVersion() {
        UUID id = UUID.randomUUID();
        Product product = new Product();
        ReflectionTestUtils.setField(product, "id", id);
        ReflectionTestUtils.setField(product, "version", 2L);
        product.setName("Widget");
        product.setUnitPrice(new BigDecimal("10.00"));

        when(productRepository.findById(id)).thenReturn(Optional.of(product));

        ProductRequest request = ProductRequest.builder()
                .name("Widget v3")
                .unitPrice(new BigDecimal("12.00"))
                .version(1L)
                .build();

        assertThrows(ObjectOptimisticLockingFailureException.class,
                () -> productService.updateProduct(id, request));
        verify(productRepository, never()).saveAndFlush(any());
    }

    @Test
    void testUpdateProductAllowsKeepingOwnSkuAndRejectsAnotherProductsSku() {
        UUID id = UUID.randomUUID();
        Product product = new Product();
        ReflectionTestUtils.setField(product, "id", id);
        ReflectionTestUtils.setField(product, "version", 0L);
        product.setSku("SKU-A");
        product.setName("Item A");
        product.setUnitPrice(new BigDecimal("10.00"));

        when(productRepository.findById(id)).thenReturn(Optional.of(product));
        when(productRepository.saveAndFlush(product)).thenReturn(product);

        ProductRequest keepSame = ProductRequest.builder()
                .sku("sku-a")
                .name("Item A Updated")
                .unitPrice(new BigDecimal("15.00"))
                .build();

        ProductResponse updated = productService.updateProduct(id, keepSame);
        assertEquals("SKU-A", updated.getSku());
        assertEquals("Item A Updated", updated.getName());
        verify(productRepository, never()).existsBySkuAndIdNot(any(), any());

        when(productRepository.existsBySkuAndIdNot("SKU-B", id)).thenReturn(true);
        ProductRequest clash = ProductRequest.builder()
                .sku("sku-b")
                .name("Item A")
                .unitPrice(new BigDecimal("15.00"))
                .build();
        assertThrows(DuplicateSkuException.class, () -> productService.updateProduct(id, clash));
    }

    @Test
    void testDeleteProductSoftArchives() {
        UUID id = UUID.randomUUID();
        Product product = new Product();
        ReflectionTestUtils.setField(product, "id", id);
        product.setName("Widget");
        product.setUnitPrice(new BigDecimal("10.00"));
        product.setActive(true);

        when(productRepository.findById(id)).thenReturn(Optional.of(product));
        when(productRepository.saveAndFlush(product)).thenReturn(product);

        productService.deleteProduct(id);

        assertFalse(product.isActive());
        verify(productRepository, times(1)).saveAndFlush(product);
        verify(productRepository, never()).delete(any(Product.class));
    }
}
