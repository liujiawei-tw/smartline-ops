package com.smartlineops.industrial;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;
import org.springframework.http.client.SimpleClientHttpRequestFactory;

@Configuration
public class IndustrialHttpConfiguration {

    @Bean
    RestClient.Builder restClientBuilder() {
        return RestClient.builder()
                .requestFactory(new SimpleClientHttpRequestFactory());
    }

    @Bean
    RestClient industrialRestClient(RestClient.Builder builder,
                                   @Value("${INDUSTRIAL_BASE_URL:http://localhost:1881}") String baseUrl) {
        return builder.baseUrl(baseUrl).build();
    }
}
