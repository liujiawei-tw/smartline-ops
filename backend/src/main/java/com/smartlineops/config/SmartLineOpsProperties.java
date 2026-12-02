package com.smartlineops.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 集中承接 application.yaml 的 SmartLine-Ops 自訂設定。 */
@Getter
@Setter
@Component("smartLineOpsProperties")
@ConfigurationProperties(prefix = "smartlineops")
public class SmartLineOpsProperties {

    private Llm llm = new Llm();
    private Embedding embedding = new Embedding();
    private Rag rag = new Rag();
    private Diagnosis diagnosis = new Diagnosis();
    private Speech speech = new Speech();
    private Simulation simulation = new Simulation();
    private Maintenance maintenance = new Maintenance();
    private Ingestion ingestion = new Ingestion();
    private Monitoring monitoring = new Monitoring();
    private Security security = new Security();

    @Getter @Setter
    public static class Llm {
        private String provider = "gemini";
        private String model = "gemini-3.5-flash-lite";
        private double temperature = 0.2;
        private int requestTimeoutSeconds = 90;
    }

    @Getter @Setter
    public static class Embedding {
        private String provider = "gemini";
        private String model = "gemini-embedding-001";
        private int dimensions = 768;
    }

    @Getter @Setter
    public static class Rag {
        private int chunkSize = 500;
        private int chunkOverlap = 80;
        private int topK = 5;
        private double similarityThreshold = 0.30;
        private boolean metadataFiltering = true;
        private boolean hybridSearch;
        private boolean reranking;
        private int maxContextChunks = 12;
    }

    @Getter @Setter
    public static class Diagnosis {
        private int maxToolCalls = 10;
        private int maxHistoryRecords = 5;
        private int maxChatMessages = 12;
        private boolean requireSourceCitation = true;
    }

    @Getter @Setter
    public static class Speech {
        private boolean enabled = true;
        private String provider = "gemini";
        private String model = "gemini-3.5-flash-lite";
        private String language = "zh-TW";
        private int maxDurationSeconds = 60;
        private int maxFileSizeMb = 10;
        private boolean retainAudio;
    }

    @Getter @Setter
    public static class Simulation {
        private int updateIntervalSeconds = 3;
        private int historyIntervalSeconds = 30;
        private int offlineAfterSeconds = 15;
        private int telemetryRetentionDays = 7;
    }

    @Getter @Setter
    public static class Maintenance {
        private boolean requireUserConfirmation = true;
        private int draftExpiryMinutes = 30;
    }

    @Getter @Setter
    public static class Ingestion {
        private int maxConcurrentJobs = 1;
        private int maxFileSizeMb = 20;
        private int maxPdfPages = 200;
        private int maxSheetRows = 5000;
        private int maxExtractedCharacters = 1_000_000;
        private String storagePath = "./data/knowledge";
    }

    @Getter @Setter
    public static class Monitoring {
        private int sseHeartbeatSeconds = 15;
    }

    @Getter @Setter
    public static class Security {
        private String industrialSecret = "";
        private String mcpInternalSecret = "";
        private String appSessionSecret = "";
        private String initialAdminPassword = "";
    }
}
