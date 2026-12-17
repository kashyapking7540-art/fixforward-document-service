package com.fixforward.document.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

class ProductServiceClientTests {

    private static final UUID PRODUCT_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private RestClient.Builder builder;
    private MockRestServiceServer server;
    private ProductServiceClient client;

    @BeforeEach
    void setUp() {
        builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new ProductServiceClient(builder, "http://product-service");
    }

    @Test
    void verifiesProductUsingCustomerBearerToken() {
        server.expect(requestTo("http://product-service/api/products/" + PRODUCT_ID))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer customer-token"))
                .andRespond(withSuccess("{\"id\":\"" + PRODUCT_ID + "\"}", MediaType.APPLICATION_JSON));

        client.verifyProductOwnership(PRODUCT_ID, "customer-token");

        server.verify();
    }

    @Test
    void rejectsProductThatIsNotOwnedOrDoesNotExist() {
        server.expect(requestTo("http://product-service/api/products/" + PRODUCT_ID))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThatThrownBy(() -> client.verifyProductOwnership(PRODUCT_ID, "customer-token"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND));

        server.verify();
    }

    @Test
    void reportsProductServiceUnavailableWithoutAllowingUpload() {
        server.expect(requestTo("http://product-service/api/products/" + PRODUCT_ID))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        assertThatThrownBy(() -> client.verifyProductOwnership(PRODUCT_ID, "customer-token"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                        .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));

        server.verify();
    }

    @Test
    void skipsProductLookupWhenDocumentIsNotLinkedToAProduct() {
        client.verifyProductOwnership(null, "customer-token");
        server.verify();
    }
}
