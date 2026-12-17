package com.fixforward.document.client;

import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

/**
 * Uses the customer's own access token so Product Service performs its
 * existing customer-scoped ownership check. Document Service never trusts
 * a productId supplied by the multipart request on its own.
 */
@Component
public class ProductServiceClient {

    private final RestClient restClient;

    public ProductServiceClient(
            RestClient.Builder builder,
            @Value("${fixforward.services.product.base-url:http://localhost:8082}") String baseUrl) {
        this.restClient = builder.baseUrl(baseUrl).build();
    }

    public void verifyProductOwnership(UUID productId, String customerAccessToken) {
        if (productId == null) {
            return;
        }
        if (customerAccessToken == null || customerAccessToken.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication token is missing");
        }

        try {
            ProductResponse product = restClient.get()
                    .uri("/api/products/{productId}", productId)
                    .headers(headers -> headers.setBearerAuth(customerAccessToken))
                    .retrieve()
                    .onStatus(status -> status.value() == HttpStatus.NOT_FOUND.value(),
                            (request, response) -> {
                                throw new ResponseStatusException(
                                        HttpStatus.NOT_FOUND, "Product not found or not accessible");
                            })
                    .onStatus(HttpStatusCode::is4xxClientError,
                            (request, response) -> {
                                throw new ResponseStatusException(
                                        HttpStatus.BAD_GATEWAY, "Product Service rejected ownership verification");
                            })
                    .onStatus(HttpStatusCode::is5xxServerError,
                            (request, response) -> {
                                throw new ResponseStatusException(
                                        HttpStatus.SERVICE_UNAVAILABLE, "Product Service is unavailable");
                            })
                    .body(ProductResponse.class);

            if (product == null || !productId.equals(product.id())) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY, "Product Service returned an invalid product response");
            }
        } catch (ResponseStatusException exception) {
            throw exception;
        } catch (ResourceAccessException exception) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "Unable to communicate with Product Service", exception);
        } catch (RestClientException exception) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY, "Unexpected response from Product Service", exception);
        }
    }

    public record ProductResponse(UUID id) {}
}
