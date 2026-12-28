package com.invox.product.controller;

import com.invox.product.dto.ProductRequest;
import com.invox.product.dto.ProductResponse;
import com.invox.product.service.ProductService;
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

import java.math.BigDecimal;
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
class ProductControllerTest {

    @Mock
    private ProductService productService;

    @InjectMocks
    private ProductController productController;

    @Test
    void testGetProducts() {
        Pageable pageable = PageRequest.of(0, 20);
        ProductResponse response = ProductResponse.builder()
                .id(UUID.randomUUID())
                .name("Consulting Hour")
                .unitPrice(new BigDecimal("150.00"))
                .active(true)
                .build();

        when(productService.getProducts("consult", true, pageable))
                .thenReturn(new PageImpl<>(List.of(response), pageable, 1));

        ResponseEntity<Page<ProductResponse>> result = productController.getProducts("consult", true, pageable);

        assertEquals(HttpStatus.OK, result.getStatusCode());
        assertNotNull(result.getBody());
        assertEquals(1, result.getBody().getTotalElements());
        assertEquals("Consulting Hour", result.getBody().getContent().get(0).getName());
    }

    @Test
    void testGetProductById() {
        UUID id = UUID.randomUUID();
        ProductResponse response = ProductResponse.builder()
                .id(id)
                .name("Consulting Hour")
                .unitPrice(new BigDecimal("150.00"))
                .build();

        when(productService.getProductById(id)).thenReturn(response);

        ResponseEntity<ProductResponse> result = productController.getProductById(id);

        assertEquals(HttpStatus.OK, result.getStatusCode());
        assertNotNull(result.getBody());
        assertEquals(id, result.getBody().getId());
    }

    @Test
    void testCreateProduct() {
        MockHttpServletRequest httpRequest = new MockHttpServletRequest("POST", "/api/v1/products");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(httpRequest));
        try {
            ProductRequest request = ProductRequest.builder()
                    .name("Consulting Hour")
                    .unitPrice(new BigDecimal("150.00"))
                    .build();

            UUID id = UUID.randomUUID();
            ProductResponse response = ProductResponse.builder()
                    .id(id)
                    .name("Consulting Hour")
                    .unitPrice(new BigDecimal("150.00"))
                    .build();

            when(productService.createProduct(request)).thenReturn(response);

            ResponseEntity<ProductResponse> result = productController.createProduct(request);

            assertEquals(HttpStatus.CREATED, result.getStatusCode());
            assertNotNull(result.getHeaders().getLocation());
            assertTrue(result.getHeaders().getLocation().toString().endsWith("/api/v1/products/" + id));
            assertNotNull(result.getBody());
            assertEquals(id, result.getBody().getId());
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
    }

    @Test
    void testUpdateProduct() {
        UUID id = UUID.randomUUID();
        ProductRequest request = ProductRequest.builder()
                .name("Senior Consulting Hour")
                .unitPrice(new BigDecimal("200.00"))
                .build();

        ProductResponse response = ProductResponse.builder()
                .id(id)
                .name("Senior Consulting Hour")
                .unitPrice(new BigDecimal("200.00"))
                .build();

        when(productService.updateProduct(id, request)).thenReturn(response);

        ResponseEntity<ProductResponse> result = productController.updateProduct(id, request);

        assertEquals(HttpStatus.OK, result.getStatusCode());
        assertNotNull(result.getBody());
        assertEquals("Senior Consulting Hour", result.getBody().getName());
    }

    @Test
    void testArchiveAndRestoreProduct() {
        UUID id = UUID.randomUUID();
        when(productService.archiveProduct(id)).thenReturn(
                ProductResponse.builder().id(id).active(false).build());
        when(productService.restoreProduct(id)).thenReturn(
                ProductResponse.builder().id(id).active(true).build());

        ResponseEntity<ProductResponse> archived = productController.archiveProduct(id);
        ResponseEntity<ProductResponse> restored = productController.restoreProduct(id);

        assertEquals(HttpStatus.OK, archived.getStatusCode());
        assertFalse(archived.getBody().isActive());
        assertEquals(HttpStatus.OK, restored.getStatusCode());
        assertTrue(restored.getBody().isActive());
    }

    @Test
    void testDeleteProduct() {
        UUID id = UUID.randomUUID();
        doNothing().when(productService).deleteProduct(id);

        ResponseEntity<Void> result = productController.deleteProduct(id);

        assertEquals(HttpStatus.NO_CONTENT, result.getStatusCode());
        verify(productService, times(1)).deleteProduct(id);
    }
}
