package com.smartlineops.synthetic;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.Instant;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.TimeZone;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class DocumentFactory {
    record Generated(String logicalId, String title, String fileName, String relativePath,
                     String contentType, String documentType, String modelCode,
                     String sha256, byte[] bytes) {}

    private final Map<String, Object> factory;
    private final List<Map<String, Object>> faultRows;
    private final Path fontPath;

    DocumentFactory(Map<String, Object> factory, List<Object> faults, Path fontPath) {
        this.factory = factory;
        this.faultRows = faults.stream().map(DatasetBuilder::map).toList();
        this.fontPath = fontPath;
    }

    List<Generated> create() throws Exception {
        List<Generated> result = new ArrayList<>();
        for (Object raw : DatasetBuilder.list(factory, "models")) {
            Map<String, Object> model = DatasetBuilder.map(raw);
            String code = DatasetBuilder.string(model, "code");
            String shortCode = code.replace("-", "");
            List<Map<String, Object>> modelFaults = faults(code);
            String manualId = "SL-PDF-" + shortCode + "-MANUAL";
            result.add(makePdf(manualId, code + " 維護手冊", "MANUAL", code, modelManual(model, modelFaults)));
        }
        result.add(makePdf("SL-PDF-LINEA-OVERVIEW", "A 線設備操作概覽", "OVERVIEW", null, overview("LINE-A")));
        result.add(makePdf("SL-PDF-LINEB-OVERVIEW", "B 線設備操作概覽", "OVERVIEW", null, overview("LINE-B")));
        result.add(makePdf("SL-PDF-SAFE-01", "設備保養安全原則", "SAFETY", null, safetyGuide(false)));
        result.add(makePdf("SL-PDF-SAFE-02", "異常回報與交接原則", "SAFETY", null, safetyGuide(true)));

        for (Object raw : DatasetBuilder.list(factory, "models")) {
            Map<String, Object> model = DatasetBuilder.map(raw);
            String code = DatasetBuilder.string(model, "code");
            String shortCode = code.replace("-", "");
            result.add(makeDocx("SL-DOCX-" + shortCode + "-SOP", code + " 排查 SOP", "SOP", code,
                    modelSop(model, faults(code))));
        }
        result.add(makeDocx("SL-DOCX-OPS-SAFE-01", "異常處理與安全交接流程", "WORKFLOW", null, genericSop(false)));
        result.add(makeDocx("SL-DOCX-OPS-SAFE-02", "維護後復歸確認流程", "WORKFLOW", null, genericSop(true)));

        for (Object raw : DatasetBuilder.list(factory, "models")) {
            Map<String, Object> model = DatasetBuilder.map(raw);
            String code = DatasetBuilder.string(model, "code");
            result.add(makeXlsx("SL-XLSX-" + code.replace("-", "") + "-REFERENCE", code + " 故障碼與保養參考", code));
        }
        for (Object raw : DatasetBuilder.list(factory, "models")) {
            Map<String, Object> model = DatasetBuilder.map(raw);
            String code = DatasetBuilder.string(model, "code");
            result.add(makeTxt("SL-TXT-" + code.replace("-", "") + "-FAQ", code + " 常見異常 FAQ", code));
        }
        if (result.size() != 30) throw new IllegalStateException("文件數量必須為 30，實際為 " + result.size());
        validateFormats(result);
        return result;
    }

    List<Map<String, Object>> metadata(List<Generated> documents) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Generated document : documents) {
            result.add(DatasetBuilder.obj("id", DatasetBuilder.id("document:" + document.logicalId() + ":v1").toString(),
                    "logicalDocumentId", DatasetBuilder.id("logical-document:" + document.logicalId()).toString(),
                    "logicalDocumentCode", document.logicalId(), "title", document.title(),
                    "filename", document.fileName(), "contentType", document.contentType(),
                    "storagePath", document.relativePath(), "sha256", document.sha256(), "version", 1,
                    "documentType", document.documentType(), "modelId", document.modelCode() == null ? null : DatasetBuilder.id("model:" + document.modelCode()).toString(),
                    "modelCode", document.modelCode(), "status", "PENDING", "currentVersion", false,
                    "synthetic", true, "uploadedByUsername", "admin", "createdAt", DatasetBuilder.ANCHOR));
        }
        return result;
    }

    private Generated makePdf(String logicalId, String title, String type, String model, List<String> text) throws Exception {
        if (!Files.isRegularFile(fontPath) || Files.size(fontPath) < 1_000_000) throw new IllegalStateException("繁中字型不存在或檔案不完整：" + fontPath);
        byte[] bytes;
        try (PDDocument document = new PDDocument()) {
            document.getDocumentInformation().setTitle(title);
            document.getDocumentInformation().setCreator("SmartLine-Ops Synthetic Data Generator");
            document.getDocumentInformation().setProducer("Apache PDFBox 3.0.8");
            Calendar fixedDate = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
            fixedDate.setTimeInMillis(Instant.parse(DatasetBuilder.ANCHOR).toEpochMilli());
            document.getDocumentInformation().setCreationDate(fixedDate);
            document.getDocumentInformation().setModificationDate(fixedDate);
            byte[] documentId = java.util.Arrays.copyOf(MessageDigest.getInstance("SHA-256").digest(logicalId.getBytes(StandardCharsets.UTF_8)), 16);
            COSArray idArray = new COSArray(); idArray.add(new COSString(documentId)); idArray.add(new COSString(documentId));
            document.getDocument().setDocumentID(idArray);
            PDType0Font font = PDType0Font.load(document, fontPath.toFile());
            List<String> wrapped = wrap(text, font, 510, 10.5f);
            int lineIndex = 0;
            while (lineIndex < wrapped.size()) {
                PDPage page = new PDPage(PDRectangle.A4);
                document.addPage(page);
                try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                    stream.beginText(); stream.setFont(font, 10.5f); stream.newLineAtOffset(48, 790);
                    int pageLines = 0;
                    while (lineIndex < wrapped.size() && pageLines < 45) {
                        String line = wrapped.get(lineIndex++);
                        stream.showText(line); stream.newLineAtOffset(0, -15); pageLines++;
                    }
                    stream.endText();
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(); document.save(out); bytes = out.toByteArray();
        }
        String fileName = logicalId + "-v1.pdf";
        return generated(logicalId, title, fileName, "pdf/" + fileName, "application/pdf", type, model, bytes);
    }

    private Generated makeDocx(String logicalId, String title, String type, String model, List<String> lines) throws Exception {
        byte[] bytes;
        try (XWPFDocument document = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            boolean first = true;
            for (String line : lines) {
                XWPFParagraph paragraph = document.createParagraph();
                if (first) { paragraph.setStyle("Title"); first = false; }
                else if (line.startsWith("## ")) paragraph.setStyle("Heading1");
                else if (line.startsWith("### ")) paragraph.setStyle("Heading2");
                paragraph.createRun().setText(line.replaceFirst("^#{1,3} ", ""));
            }
            XWPFTable table = document.createTable();
            XWPFTableRow header = table.getRow(0);
            header.getCell(0).setText("檢查項目"); header.addNewTableCell().setText("原則");
            for (String[] row : List.of(
                    new String[]{"設備與型號", "依設備代碼核對對應型號文件，不套用其他型號的同碼說明。"},
                    new String[]{"觀察時間", "記錄資料時間與狀態；資料過期時先標示缺口。"},
                    new String[]{"安全處置", "由授權人員依實際廠區程序及設備文件處理。"})) {
                XWPFTableRow cells = table.createRow(); cells.getCell(0).setText(row[0]); cells.getCell(1).setText(row[1]);
            }
            document.write(out); bytes = canonicalizeOpenXml(out.toByteArray());
        }
        String fileName = logicalId + "-v1.docx";
        return generated(logicalId, title, fileName, "docx/" + fileName,
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", type, model, bytes);
    }

    private Generated makeXlsx(String logicalId, String title, String modelCode) throws Exception {
        Map<String, Object> model = model(modelCode);
        List<Map<String, Object>> modelFaults = faults(modelCode);
        byte[] bytes;
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XSSFSheet faultsSheet = workbook.createSheet("故障碼");
            row(faultsSheet, 0, "型號", "故障碼", "名稱", "嚴重度", "說明", "關聯 SOP");
            int rowNo = 1;
            for (Map<String, Object> fault : modelFaults) row(faultsSheet, rowNo++, modelCode,
                    DatasetBuilder.string(fault, "code"), DatasetBuilder.string(fault, "title"),
                    DatasetBuilder.string(fault, "severity"), DatasetBuilder.string(fault, "description"),
                    "SL-DOCX-" + modelCode.replace("-", "") + "-SOP");
            faultsSheet.createFreezePane(0, 1); faultsSheet.setAutoFilter(new org.apache.poi.ss.util.CellRangeAddress(0, rowNo - 1, 0, 5));

            XSSFSheet specSheet = workbook.createSheet("模擬規格");
            row(specSheet, 0, "型號", "指標", "單位", "正常下限", "正常上限", "說明");
            Map<String, Object> specs = DatasetBuilder.map(model.get("specs")); rowNo = 1;
            for (Map.Entry<String, Object> entry : specs.entrySet()) {
                Map<String, Object> details = DatasetBuilder.map(entry.getValue());
                row(specSheet, rowNo++, modelCode, entry.getKey(), details.get("unit"), details.get("normalMin"), details.get("normalMax"),
                        modelCode.equals("CV-B200") && entry.getKey().equals("driveTempC") ? "此為驅動器指標，情境異常範圍為 75–85°C。" : "作品集模擬觀察範圍，非實機門檻。");
            }
            specSheet.createFreezePane(0, 1);

            XSSFSheet maintenanceSheet = workbook.createSheet("保養週期");
            row(maintenanceSheet, 0, "項目", "觀察頻率", "記錄內容", "注意事項");
            row(maintenanceSheet, 1, "外觀與狀態", "依現場計畫", "異常、時間與設備狀態", "由授權人員依廠內規範執行。" );
            row(maintenanceSheet, 2, "感測與回報", "發生異常時", "型號、告警碼與前後讀值", "不可只靠單一告警碼推定根因。" );
            row(maintenanceSheet, 3, "維護後觀察", "處置後", "復歸條件與確認者", "模擬資料不代表實機安全條件。" );
            for (XSSFSheet sheet : List.of(faultsSheet, specSheet, maintenanceSheet)) {
                for (int c = 0; c < sheet.getRow(0).getLastCellNum(); c++) sheet.autoSizeColumn(c);
            }
            workbook.write(out); bytes = canonicalizeOpenXml(out.toByteArray());
        }
        String fileName = logicalId + "-v1.xlsx";
        return generated(logicalId, title, fileName, "xlsx/" + fileName,
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "REFERENCE", modelCode, bytes);
    }

    private Generated makeTxt(String logicalId, String title, String modelCode) throws Exception {
        Map<String, Object> model = model(modelCode);
        List<String> lines = new ArrayList<>();
        lines.add("文件代碼：" + logicalId + " | 版本：1 | 適用型號：" + modelCode + " | 類型：FAQ");
        lines.add("範圍：SmartLine-Ops 虛擬產線模擬設備；非實機維修指引。");
        lines.add("常見問題與核對方向");
        for (Map<String, Object> fault : faults(modelCode)) {
            lines.add("問：" + DatasetBuilder.string(fault, "code") + " 代表什麼？");
            lines.add("答：" + DatasetBuilder.string(fault, "title") + "。" + DatasetBuilder.string(fault, "description"));
            lines.add("問：可以只依告警碼確認原因嗎？");
            lines.add("答：不可以。先核對設備型號、資料時間及相關量測；根因須由授權工程師依現場證據確認。");
        }
        lines.add("型號正常觀察範圍");
        lines.add(specSummary(model));
        lines.add("安全：任何檢查與處置均依實際廠區安全程序及該設備文件，由授權人員執行。");
        byte[] bytes = (String.join("\n", lines) + "\n").getBytes(StandardCharsets.UTF_8);
        String fileName = logicalId + "-v1.txt";
        return generated(logicalId, title, fileName, "txt/" + fileName, "text/plain; charset=utf-8", "FAQ", modelCode, bytes);
    }

    private List<String> modelManual(Map<String, Object> model, List<Map<String, Object>> codes) {
        List<String> lines = new ArrayList<>(); String code = DatasetBuilder.string(model, "code");
        lines.add(code + " 維護手冊"); lines.add("文件代碼：SL-PDF-" + code.replace("-", "") + "-MANUAL | 版本：1 | 適用型號：" + code + " | 文件類型：維護手冊");
        lines.add("適用範圍"); lines.add(DatasetBuilder.string(model, "description") + " 本文件供虛擬產線查詢與模擬資料驗收使用，不代表實機製造商規格。");
        lines.add("正常觀察值"); lines.add(specSummary(model));
        lines.add("告警碼與初步核對");
        for (Map<String, Object> fault : codes) {
            lines.add(DatasetBuilder.string(fault, "code") + "｜" + DatasetBuilder.string(fault, "title") + "｜" + DatasetBuilder.string(fault, "severity"));
            lines.add(DatasetBuilder.string(fault, "description") + " 核對設備型號、資料時間、前後狀態及關聯告警；單一告警不足以確認根因。");
        }
        lines.add("維護記錄"); lines.add("記錄設備代碼、型號、觀察時間、量測與處置結果。失敗的嘗試應保留，後續成功處置另建記錄。未確認的原因須明確標示未確認。");
        lines.add("安全限制"); lines.add("由授權人員依實際廠區的安全隔離程序、正式設備手冊與主管要求處置；本文件不提供電氣參數、保護裝置旁路或帶電作業步驟。");
        return lines;
    }

    private List<String> modelSop(Map<String, Object> model, List<Map<String, Object>> codes) {
        String code = DatasetBuilder.string(model, "code");
        List<String> lines = new ArrayList<>(List.of(code + " 排查 SOP", "文件代碼：SL-DOCX-" + code.replace("-", "") + "-SOP | 版本：1 | 適用型號：" + code + " | 文件類型：排查程序",
                "## 1. 確認設備上下文", "以設備代碼確認型號與產線，確認觀察時間和狀態新鮮度。資料過期或設備離線時，保留已知告警並標示資料缺口。",
                "## 2. 依型號核對告警", "僅使用本型號對應的故障碼定義；不同型號即使代碼相同，也可能代表不同量測來源或現象。"));
        for (Map<String, Object> fault : codes) {
            lines.add("### " + DatasetBuilder.string(fault, "code") + "｜" + DatasetBuilder.string(fault, "title"));
            lines.add(DatasetBuilder.string(fault, "description") + " 比較事件前後指標、狀態及同時間關聯告警；記錄證據，不將告警本身當成根因。");
        }
        lines.add("## 3. 處理與記錄"); lines.add("依實際廠區規範由授權工程師處置。維修每次嘗試均獨立記錄；若首次未排除異常，再記錄後續嘗試，不覆寫失敗紀錄。只有現場確認後才記為已確認原因。" );
        lines.add("## 4. 限制"); lines.add("此 SOP 僅為虛擬資料集的高階排查流程，不包含品牌專用參數或危險操作；所有實機操作須依正式文件與廠區安全程序。" );
        return lines;
    }

    private List<String> overview(String lineCode) {
        List<Map<String, Object>> equipment = DatasetBuilder.list(factory, "equipment").stream().map(DatasetBuilder::map)
                .filter(row -> lineCode.equals(DatasetBuilder.string(row, "lineCode"))).toList();
        List<String> lines = new ArrayList<>(List.of(lineCode + " 設備操作概覽", "文件代碼：SL-PDF-" + lineCode.replace("-", "") + "-OVERVIEW | 版本：1 | 適用範圍：" + lineCode + " | 文件類型：設備概覽",
                "流程與設備", "本產線依序由進料輸送帶、組裝機械手臂與 AOI 檢測設備組成。上下游狀態可協助解讀等待現象，但不同設備的事件仍分開處理。"));
        for (Map<String, Object> eq : equipment) lines.add(DatasetBuilder.string(eq, "code") + "｜" + DatasetBuilder.string(eq, "name") + "｜型號 " + DatasetBuilder.string(eq, "modelCode") + "｜位置 " + eq.get("position"));
        lines.add("觀察原則"); lines.add("警告不一定代表設備停止；FAULT 類告警依模擬邏輯使相關設備停止。OFFLINE 表示資料新鮮度不足，保留已知告警，不以缺少心跳自動清除事件。" );
        lines.add("限制"); lines.add("此概覽描述虛擬產線關係，不作為實廠控制邏輯或安全連鎖規格。" );
        return lines;
    }

    private List<String> safetyGuide(boolean handoff) {
        String id = handoff ? "SL-PDF-SAFE-02" : "SL-PDF-SAFE-01";
        List<String> lines = new ArrayList<>(List.of(handoff ? "異常回報與交接原則" : "設備保養安全原則",
                "文件代碼：" + id + " | 版本：1 | 適用範圍：全廠 | 文件類型：安全與保養",
                "適用範圍", "本文件只提供一般安全管理原則，不取代正式設備手冊、法規、廠內作業許可或專業判斷。"));
        if (!handoff) {
            lines.add("作業前確認"); lines.add("由具資格且獲授權的人員依廠區程序辨識設備、風險、隔離與復歸責任。若設備狀態或隔離條件不清楚，停止工作並尋求主管或安全人員協助。" );
            lines.add("異常期間"); lines.add("保留告警、設備狀態與觀察時間；不要旁路防護、帶電拆解或依未確認的 AI 建議操作。" );
            lines.add("維護後"); lines.add("由授權人員確認工作區與設備符合正式復歸條件，記錄執行人、結果及待追蹤事項。" );
        } else {
            lines.add("回報內容"); lines.add("記錄設備代碼、型號、告警碼、發生與解除時間、指標及觀察來源。資料中斷或時間不明時直接標示缺口，不推測精確發生時間。" );
            lines.add("交接內容"); lines.add("區分已觀察事實、文件內容、歷史處置結果與待確認假設。失敗嘗試不覆寫；根因僅在有現場證據且經授權人員確認後標記確認。" );
            lines.add("升級處理"); lines.add("涉及安全連鎖、異常溫升或不可靠通訊時，依現場程序保持安全狀態並通知負責人員。" );
        }
        return lines;
    }

    private List<String> genericSop(boolean restore) {
        String title = restore ? "維護後復歸確認流程" : "異常處理與安全交接流程";
        return List.of(title, "文件代碼：SL-DOCX-OPS-SAFE-0" + (restore ? "2" : "1") + " | 版本：1 | 適用範圍：全廠 | 文件類型：安全作業流程",
                "## 1. 核對資料", "確認設備代碼、型號、事件時間與資料新鮮度；告警碼以型號為範圍查詢。遇到離線或缺少時間資訊時，註明缺口。",
                restore ? "## 2. 復歸確認" : "## 2. 安全處置",
                restore ? "由獲授權人員依實際設備手冊與廠區復歸程序逐項確認。平台模擬恢復不代表實機復歸已完成。" : "由具資格人員依正式程序處置；不旁路防護、不進行未授權帶電操作。",
                "## 3. 記錄與交接", "保留每次維修嘗試、結果、執行者與證據。未確認原因須維持未確認；AI 建議不構成維修確認。",
                "## 4. 停止條件", "若安全條件、設備狀態或授權不明，停止作業並向主管或安全負責人升級。" );
    }

    private String specSummary(Map<String, Object> model) {
        Map<String, Object> specs = DatasetBuilder.map(model.get("specs"));
        List<String> values = new ArrayList<>();
        for (Map.Entry<String, Object> entry : specs.entrySet()) {
            Map<String, Object> spec = DatasetBuilder.map(entry.getValue());
            if (spec.containsKey("normalMin")) values.add(entry.getKey() + " " + spec.get("normalMin") + "–" + spec.get("normalMax") + " " + spec.get("unit"));
            else values.add(entry.getKey() + " " + spec.get("normal") + ("boolean".equals(spec.get("unit")) ? "" : " " + spec.get("unit")));
        }
        return String.join("；", values) + "。此為虛擬型號正常觀察範圍，不是實機安全門檻。";
    }

    private List<Map<String, Object>> faults(String modelCode) {
        return faultRows.stream().filter(row -> modelCode.equals(DatasetBuilder.string(row, "modelCode"))).toList();
    }
    private Map<String, Object> model(String code) {
        return DatasetBuilder.list(factory, "models").stream().map(DatasetBuilder::map)
                .filter(row -> code.equals(DatasetBuilder.string(row, "code"))).findFirst().orElseThrow();
    }

    private static void row(XSSFSheet sheet, int index, Object... values) {
        var row = sheet.createRow(index);
        for (int i = 0; i < values.length; i++) {
            var cell = row.createCell(i); Object value = values[i];
            if (value == null) cell.setBlank();
            else if (value instanceof Number number) cell.setCellValue(number.doubleValue());
            else cell.setCellValue(String.valueOf(value));
        }
    }

    private static List<String> wrap(List<String> lines, PDType0Font font, float maxWidth, float size) throws IOException {
        List<String> result = new ArrayList<>();
        for (String input : lines) {
            if (input.isBlank()) { result.add(""); continue; }
            StringBuilder current = new StringBuilder();
            for (int offset = 0; offset < input.length();) {
                int cp = input.codePointAt(offset); String unit = new String(Character.toChars(cp)); offset += Character.charCount(cp);
                String candidate = current + unit;
                if (!current.isEmpty() && font.getStringWidth(candidate) / 1000f * size > maxWidth) {
                    result.add(current.toString()); current.setLength(0);
                }
                current.append(unit);
            }
            result.add(current.toString());
        }
        return result;
    }

    private static Generated generated(String logicalId, String title, String fileName, String relative,
                                       String contentType, String type, String modelCode, byte[] bytes) throws Exception {
        String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        return new Generated(logicalId, title, fileName, "synthetic-data/documents/" + relative,
                contentType, type, modelCode, sha, bytes);
    }

    /** ZIP 套件中繼資料固定化，確保 POI 文件重跑時 checksum 不因時間戳改變。 */
    private static byte[] canonicalizeOpenXml(byte[] source) throws Exception {
        Map<String, byte[]> entries = new TreeMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(source))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                byte[] content = zip.readAllBytes();
                if ("docProps/core.xml".equals(entry.getName())) {
                    String xml = new String(content, StandardCharsets.UTF_8);
                    xml = xml.replaceAll("(?s)<dcterms:created\\b[^>]*>.*?</dcterms:created>", "<dcterms:created xsi:type=\"dcterms:W3CDTF\">" + DatasetBuilder.ANCHOR + "</dcterms:created>");
                    xml = xml.replaceAll("(?s)<dcterms:modified\\b[^>]*>.*?</dcterms:modified>", "<dcterms:modified xsi:type=\"dcterms:W3CDTF\">" + DatasetBuilder.ANCHOR + "</dcterms:modified>");
                    content = xml.getBytes(StandardCharsets.UTF_8);
                }
                entries.put(entry.getName(), content);
            }
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(output, StandardCharsets.UTF_8)) {
            zip.setLevel(9);
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                ZipEntry canonical = new ZipEntry(entry.getKey());
                canonical.setTimeLocal(LocalDateTime.of(1980, 1, 1, 0, 0));
                canonical.setComment(null); canonical.setExtra(new byte[0]);
                zip.putNextEntry(canonical); zip.write(entry.getValue()); zip.closeEntry();
            }
        }
        return output.toByteArray();
    }

    static void validateFormats(List<Generated> docs) throws Exception {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Generated doc : docs) {
            String extension = doc.fileName().substring(doc.fileName().lastIndexOf('.') + 1);
            counts.merge(extension, 1, Integer::sum);
            switch (extension) {
                case "pdf" -> validatePdf(doc.bytes());
                case "docx" -> validateDocx(doc.bytes());
                case "xlsx" -> validateXlsx(doc.bytes());
                case "txt" -> validateTxt(doc.bytes());
                default -> throw new IllegalArgumentException("未支援文件副檔名：" + extension);
            }
        }
        if (!counts.equals(Map.of("pdf", 10, "docx", 8, "xlsx", 6, "txt", 6))) throw new IllegalStateException("文件格式數量錯誤：" + counts);
    }

    static String validatePdf(byte[] bytes) throws Exception {
        try (PDDocument document = Loader.loadPDF(bytes)) {
            if (document.getNumberOfPages() < 1) throw new IllegalStateException("PDF 沒有頁面");
            PDFTextStripper stripper = new PDFTextStripper();
            String text = stripper.getText(document);
            if (text.isBlank() || !text.matches("(?s).*[一-鿿].*")) throw new IllegalStateException("PDF 無法抽取繁中文字");
            for (PDPage page : document.getPages()) {
                for (var name : page.getResources().getFontNames()) {
                    if (!page.getResources().getFont(name).isEmbedded()) throw new IllegalStateException("PDF 字型未嵌入：" + name);
                }
            }
            return text;
        }
    }

    static void validateDocx(byte[] bytes) throws Exception {
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            String text = String.join(" ", document.getParagraphs().stream().map(XWPFParagraph::getText).toList());
            if (!text.contains("文件代碼：") || !text.matches("(?s).*[一-鿿].*")) throw new IllegalStateException("DOCX 段落無法解析或缺少標頭");
            if (document.getTables().isEmpty() || document.getTables().get(0).getRows().size() < 2) throw new IllegalStateException("DOCX 表格無法解析");
        }
    }

    static void validateXlsx(byte[] bytes) throws Exception {
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            if (workbook.getNumberOfSheets() != 3) throw new IllegalStateException("XLSX 工作表數錯誤");
            for (int i = 0; i < workbook.getNumberOfSheets(); i++) {
                XSSFSheet sheet = workbook.getSheetAt(i);
                if (sheet.getPhysicalNumberOfRows() < 2 || sheet.getRow(0) == null) throw new IllegalStateException("XLSX 工作表缺標頭或資料：" + sheet.getSheetName());
            }
        }
    }

    static void validateTxt(byte[] bytes) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (!text.contains("文件代碼：") || !text.matches("(?s).*[一-鿿].*") || text.lines().count() < 10) throw new IllegalStateException("TXT 無法解析或內容不足");
    }
}
