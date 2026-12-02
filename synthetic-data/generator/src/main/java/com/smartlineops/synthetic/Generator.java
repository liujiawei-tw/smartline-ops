package com.smartlineops.synthetic;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

public final class Generator {
    private static final String MANIFEST_PATH = "synthetic-data/manifest.json";

    private Generator() {}

    public static void main(String[] args) throws Exception {
        String mode = args.length == 0 ? "generate" : args[0];
        Path root = locateRoot(args.length > 1 ? Path.of(args[1]) : Path.of("."));
        if ("validate".equals(mode)) {
            DataValidator.validateFiles(root);
            System.out.println("PASS：seed FK/時間/筆數、30 份原始文件解析與 SHA-256、manifest、scenario、gold 題數及字型授權均符合規格。");
            return;
        }
        if (!"generate".equals(mode)) throw new IllegalArgumentException("使用 generate 或 validate");

        Map<String, Object> factory = readObject(root.resolve("synthetic-data/specification/factory-spec.json"));
        List<Object> faultSpec = readArray(root.resolve("synthetic-data/specification/fault-codes.json"));
        List<Object> scenarioSpec = readArray(root.resolve("synthetic-data/specification/simulation-scenarios.json"));
        validateSpecifications(root, factory, faultSpec, scenarioSpec);

        DocumentFactory documentsFactory = new DocumentFactory(factory, faultSpec,
                root.resolve("synthetic-data/resources/fonts/NotoSansTC-Variable.ttf"));
        List<DocumentFactory.Generated> documents = documentsFactory.create();
        DatasetBuilder builder = new DatasetBuilder(factory, faultSpec);
        Map<String, Object> seed = builder.build(documentsFactory.metadata(documents));

        Map<String, byte[]> outputs = new LinkedHashMap<>();
        for (DocumentFactory.Generated document : documents) outputs.put(document.relativePath(), document.bytes());
        outputs.put("synthetic-data/database/seed.json", Json.pretty(seed).getBytes(StandardCharsets.UTF_8));
        outputs.put("synthetic-data/scenarios/scenarios.json", Json.pretty(DatasetBuilder.obj(
                "datasetVersion", "1.0.0", "seed", DatasetBuilder.SEED, "scenarios", scenarioSpec)).getBytes(StandardCharsets.UTF_8));
        outputs.put("synthetic-data/evaluation/gold.json", Json.pretty(GoldFactory.create()).getBytes(StandardCharsets.UTF_8));
        byte[] manifest = manifest(outputs);
        publishSafely(root, outputs, manifest);
        DataValidator.validateFiles(root);
        System.out.println("PASS：已確定性生成 2 線、6 設備、6 型號、30 故障碼、70 incidents、100 歷史告警、80 維修、30 回饋、30 原始文件、12 情境與 30 gold 題。");
        System.out.println("依賴：Java 21、Apache PDFBox 3.0.8、Apache POI OOXML 5.5.1；輸出經 PDF 文字抽取、DOCX/XLSX 解析、FK/時序/hash 驗證。");
    }

    private static void validateSpecifications(Path root, Map<String, Object> factory,
                                               List<Object> faults, List<Object> scenarios) throws Exception {
        if (((Number) factory.get("seed")).longValue() != DatasetBuilder.SEED || !DatasetBuilder.ANCHOR.equals(factory.get("anchor"))) {
            throw new IllegalStateException("factory-spec seed 或 anchor 與生成契約不一致");
        }
        if (DatasetBuilder.list(factory, "lines").size() != 2 || DatasetBuilder.list(factory, "equipment").size() != 6
                || DatasetBuilder.list(factory, "models").size() != 6 || faults.size() != 30 || scenarios.size() != 12) {
            throw new IllegalStateException("固定規格筆數錯誤");
        }
        List<Object> modelFile = readArray(root.resolve("synthetic-data/specification/equipment-models.json"));
        if (!Json.pretty(modelFile).equals(Json.pretty(DatasetBuilder.list(factory, "models")))) {
            throw new IllegalStateException("equipment-models.json 與 factory-spec.json models 不一致");
        }
        Map<String, Integer> byModel = new LinkedHashMap<>();
        for (Object raw : faults) {
            Map<String, Object> fault = DatasetBuilder.map(raw);
            byModel.merge(DatasetBuilder.string(fault, "modelCode"), 1, Integer::sum);
        }
        if (byModel.size() != 6 || byModel.values().stream().anyMatch(count -> count != 5)) throw new IllegalStateException("每型號必須有 5 個故障碼");
    }

    private static byte[] manifest(Map<String, byte[]> outputs) throws Exception {
        List<Map<String, Object>> files = new ArrayList<>();
        for (Map.Entry<String, byte[]> entry : outputs.entrySet()) {
            files.add(DatasetBuilder.obj("path", entry.getKey(), "sha256", sha256(entry.getValue()), "sizeBytes", entry.getValue().length));
        }
        Map<String, Object> manifest = DatasetBuilder.obj("generator", "smartline-ops-synthetic-data",
                "generatorVersion", DatasetBuilder.GENERATOR_VERSION, "seed", DatasetBuilder.SEED,
                "anchor", DatasetBuilder.ANCHOR, "generatedAt", DatasetBuilder.ANCHOR,
                "runtimeContainsGold", false, "runtimeContainsScenarioTruth", false, "files", files);
        return Json.pretty(manifest).getBytes(StandardCharsets.UTF_8);
    }

    private static void publishSafely(Path root, Map<String, byte[]> outputs, byte[] manifest) throws Exception {
        Path manifestFile = root.resolve(MANIFEST_PATH);
        SetHolder previouslyOwned = readOwnership(manifestFile);
        List<String> generatedPaths = new ArrayList<>(outputs.keySet());
        generatedPaths.add(MANIFEST_PATH);
        for (String relative : generatedPaths) {
            Path destination = root.resolve(relative).normalize();
            if (!destination.startsWith(root.normalize())) throw new IllegalStateException("輸出路徑超出工作根目錄：" + relative);
            if (Files.exists(destination) && !previouslyOwned.paths.contains(relative)) {
                throw new IllegalStateException("將保留既有資料；輸出路徑已有非本生成器管理檔案：" + relative);
            }
        }

        Path staging = Files.createTempDirectory(root.resolve("synthetic-data"), ".generator-staging-");
        try {
            for (Map.Entry<String, byte[]> entry : outputs.entrySet()) {
                Path staged = staging.resolve(entry.getKey().substring("synthetic-data/".length()));
                Files.createDirectories(staged.getParent()); Files.write(staged, entry.getValue());
            }
            Files.write(staging.resolve("manifest.json"), manifest);
            for (String relative : outputs.keySet()) {
                Path source = staging.resolve(relative.substring("synthetic-data/".length()));
                Path target = root.resolve(relative); Files.createDirectories(target.getParent());
                moveReplace(source, target);
            }
            Files.createDirectories(manifestFile.getParent()); moveReplace(staging.resolve("manifest.json"), manifestFile);
        } finally {
            deleteOwnedStaging(staging);
        }
    }

    private static SetHolder readOwnership(Path manifestFile) throws Exception {
        SetHolder owned = new SetHolder();
        if (!Files.exists(manifestFile)) return owned;
        Map<String, Object> old = readObject(manifestFile);
        if (!"smartline-ops-synthetic-data".equals(old.get("generator"))) throw new IllegalStateException("既有 manifest 不是本生成器所管理，停止覆寫。");
        for (Object raw : DatasetBuilder.list(old, "files")) {
            owned.paths.add(DatasetBuilder.string(DatasetBuilder.map(raw), "path"));
        }
        owned.paths.add(MANIFEST_PATH);
        return owned;
    }

    private static void moveReplace(Path source, Path target) throws IOException {
        try { Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
        catch (java.nio.file.AtomicMoveNotSupportedException ex) { Files.move(source, target, StandardCopyOption.REPLACE_EXISTING); }
    }

    private static void deleteOwnedStaging(Path staging) throws IOException {
        if (!Files.exists(staging)) return;
        Files.walkFileTree(staging, new SimpleFileVisitor<>() {
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException { Files.delete(file); return FileVisitResult.CONTINUE; }
            @Override public FileVisitResult postVisitDirectory(Path dir, IOException error) throws IOException { if (error != null) throw error; Files.delete(dir); return FileVisitResult.CONTINUE; }
        });
    }

    private static Map<String, Object> readObject(Path path) throws Exception {
        return DatasetBuilder.map(Json.parse(Files.readString(path, StandardCharsets.UTF_8)));
    }
    private static List<Object> readArray(Path path) throws Exception { return castList(Json.parse(Files.readString(path, StandardCharsets.UTF_8))); }
    @SuppressWarnings("unchecked") private static List<Object> castList(Object value) { return (List<Object>) value; }

    private static Path locateRoot(Path candidate) {
        Path path = candidate.toAbsolutePath().normalize();
        while (path != null) {
            if (Files.isRegularFile(path.resolve("synthetic-data/specification/factory-spec.json"))) return path;
            path = path.getParent();
        }
        throw new IllegalStateException("找不到 smartline-ops 專案根目錄；請從 repo 執行或傳入 root path。");
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static final class SetHolder { private final java.util.Set<String> paths = new java.util.HashSet<>(); }
}
