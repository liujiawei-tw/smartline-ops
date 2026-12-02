package com.smartlineops.industrial;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClient;

class IndustrialHttpConfigurationTest {

    @Test
    void industrialRestClientBuilderUsesSimpleRequestFactory() {
        RestClient.Builder builder = new IndustrialHttpConfiguration().restClientBuilder();

        assertThat(ReflectionTestUtils.getField(builder, "requestFactory"))
                .isInstanceOf(SimpleClientHttpRequestFactory.class);
    }
}
