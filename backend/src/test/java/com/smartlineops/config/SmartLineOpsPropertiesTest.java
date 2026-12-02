package com.smartlineops.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class SmartLineOpsPropertiesTest {

    @Test
    void bindsNestedSmartLineOpsSettings() {
        var source = new MapConfigurationPropertySource(Map.of(
                "smartlineops.rag.chunk-size", "640",
                "smartlineops.speech.max-file-size-mb", "8",
                "smartlineops.security.industrial-secret", "internal-test"));

        SmartLineOpsProperties properties = new Binder(source)
                .bind("smartlineops", Bindable.of(SmartLineOpsProperties.class)).orElseThrow(IllegalStateException::new);

        assertThat(properties.getRag().getChunkSize()).isEqualTo(640);
        assertThat(properties.getSpeech().getMaxFileSizeMb()).isEqualTo(8);
        assertThat(properties.getSecurity().getIndustrialSecret()).isEqualTo("internal-test");
    }
}
