package com.smartlineops.knowledge;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import com.smartlineops.config.SmartLineOpsProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class DocumentExtractor {

    private final SmartLineOpsProperties properties;

    public List<TextBlock> extract(Path path, String filename) throws Exception {
        String extension = extension(filename);
        return switch (extension) {
            case "pdf" -> extractPdf(path);
            case "docx" -> extractDocx(path);
            case "xlsx" -> extractXlsx(path);
            case "txt" -> extractText(path);
            default -> throw new IllegalArgumentException("僅支援 PDF、DOCX、XLSX 與 TXT 文件。");
        };
    }

    private List<TextBlock> extractPdf(Path path) throws Exception {
        List<TextBlock> blocks = new ArrayList<>();
        try (var pdf = Loader.loadPDF(path.toFile())) {
            int maxPages = properties.getIngestion().getMaxPdfPages();
            // 解析前先限制頁數，避免單一文件佔用過多 CPU 與記憶體。
            if (pdf.getNumberOfPages() > maxPages) throw new IllegalArgumentException("PDF 頁數不可超過 " + maxPages + " 頁。");
            PDFTextStripper stripper = new PDFTextStripper();
            for (int page = 1; page <= pdf.getNumberOfPages(); page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String text = stripper.getText(pdf).strip();
                if (!text.isBlank()) blocks.add(new TextBlock(text, Map.of("page", page)));
            }
        }
        if (blocks.isEmpty()) throw new IllegalArgumentException("PDF 沒有可抽取的文字內容；不支援掃描影像 PDF。");
        return blocks;
    }

    private List<TextBlock> extractDocx(Path path) throws Exception {
        List<TextBlock> blocks = new ArrayList<>();
        try (InputStream input = Files.newInputStream(path); XWPFDocument document = new XWPFDocument(input)) {
            int paragraph = 0;
            int table = 0;
            for (IBodyElement element : document.getBodyElements()) {
                if (element instanceof XWPFParagraph item) {
                    paragraph++;
                    String text = item.getText().strip();
                    if (!text.isBlank()) blocks.add(new TextBlock(text, Map.of("paragraph", paragraph)));
                } else if (element instanceof XWPFTable item) {
                    table++;
                    int rowNumber = 0;
                    for (var row : item.getRows()) {
                        rowNumber++;
                        List<String> cells = row.getTableCells().stream().map(cell -> cell.getText().strip()).toList();
                        if (cells.stream().allMatch(String::isBlank)) continue;
                        String text = String.join(" | ", cells).strip();
                        if (!text.isBlank()) blocks.add(new TextBlock(text, Map.of("table", table, "row", rowNumber)));
                    }
                }
            }
        }
        requireText(blocks);
        return blocks;
    }

    private List<TextBlock> extractXlsx(Path path) throws Exception {
        List<TextBlock> blocks = new ArrayList<>();
        try (InputStream input = Files.newInputStream(path); Workbook workbook = WorkbookFactory.create(input)) {
            DataFormatter formatter = new DataFormatter();
            int maxRows = properties.getIngestion().getMaxSheetRows();
            int totalRows = 0;
            for (int sheetIndex = 0; sheetIndex < workbook.getNumberOfSheets(); sheetIndex++) {
                var sheet = workbook.getSheetAt(sheetIndex);
                int first = sheet.getFirstRowNum();
                int last = sheet.getLastRowNum();
                for (int rowIndex = first; rowIndex <= last; rowIndex++) {
                    if (++totalRows > maxRows) throw new IllegalArgumentException("試算表總列數不可超過 " + maxRows + " 列。");
                    Row row = sheet.getRow(rowIndex);
                    if (row == null) continue;
                    List<String> cells = new ArrayList<>();
                    for (int column = 0; column < row.getLastCellNum(); column++) {
                        var cell = row.getCell(column, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
                        cells.add(cell == null ? "" : formatter.formatCellValue(cell));
                    }
                    if (cells.stream().allMatch(String::isBlank)) continue;
                    String text = String.join(" | ", cells).strip();
                    if (!text.isBlank()) blocks.add(new TextBlock(text, Map.of("sheet", sheet.getSheetName(), "row", rowIndex + 1)));
                }
            }
        }
        requireText(blocks);
        return blocks;
    }

    private List<TextBlock> extractText(Path path) throws Exception {
        String text = Files.readString(path, StandardCharsets.UTF_8);
        String[] lines = text.split("\\R", -1);
        List<TextBlock> blocks = new ArrayList<>();
        for (int i = 0; i < lines.length; i++) {
            if (!lines[i].isBlank()) blocks.add(new TextBlock(lines[i].strip(), Map.of("line", i + 1)));
        }
        requireText(blocks);
        return blocks;
    }

    private void requireText(List<TextBlock> blocks) {
        if (blocks.isEmpty()) throw new IllegalArgumentException("文件中沒有可抽取的文字內容。");
    }

    private String extension(String filename) {
        int dot = filename.lastIndexOf('.');
        return dot < 0 ? "" : filename.substring(dot + 1).toLowerCase(java.util.Locale.ROOT);
    }

    public record TextBlock(String text, Map<String, Object> locator) { }
}
