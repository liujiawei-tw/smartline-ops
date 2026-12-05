package com.smartlineops.config;

import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/** 監控及人工維修不能依賴雲端 AI 憑證才能啟動。僅停用缺少憑證的模型自動設定，保留 MCP 與其餘服務。 */
public final class OptionalGeminiEnvironment implements EnvironmentPostProcessor, Ordered {
    @Override
    public int getOrder() { return Ordered.LOWEST_PRECEDENCE; }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String provider=environment.getProperty("spring.ai.model.chat","google-genai");
        if(!"google-genai".equals(provider))return;
        String key=environment.getProperty("spring.ai.google.genai.api-key","");
        // 本案 Gemini 使用 API Key；空白值不是有效設定。不要全域 lazy initialization 或提供假金鑰。
        if(key==null || key.isBlank()){
            environment.getPropertySources().addFirst(new MapPropertySource("smartlineOptionalGemini",
                    Map.of("spring.ai.model.chat","none")));
        }
    }
}
