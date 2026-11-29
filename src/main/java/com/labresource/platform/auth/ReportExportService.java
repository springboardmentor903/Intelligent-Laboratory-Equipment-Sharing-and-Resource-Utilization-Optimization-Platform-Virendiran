package com.labresource.platform.auth;

import com.lowagie.text.Chunk;
import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.pdf.ColumnText;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfPageEventHelper;
import com.lowagie.text.pdf.PdfWriter;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.time.OffsetDateTime;
import java.util.*;

@Service
public class ReportExportService {
    @SuppressWarnings("deprecation")
    public void writeExcel(Map<String,Object> report, OutputStream output) throws IOException {
        try (SXSSFWorkbook workbook = new SXSSFWorkbook(100)) {
            workbook.setCompressTempFiles(true);
            CellStyle header = workbook.createCellStyle();
            org.apache.poi.ss.usermodel.Font bold = workbook.createFont();
            bold.setBold(true);
            header.setFont(bold);
            CellStyle amount = workbook.createCellStyle();
            amount.setDataFormat(workbook.createDataFormat().getFormat("#,##0.00"));
            CellStyle percent = workbook.createCellStyle();
            percent.setDataFormat(workbook.createDataFormat().getFormat("0.00\\%"));

            Sheet info = workbook.createSheet("Report Info");
            int infoRow = 0;
            put(info, infoRow++, "Report", report.get("title"));
            put(info, infoRow++, "Generated at", report.get("generatedAt"));
            if (report.get("filters") instanceof Map<?,?> filters) {
                for (Map.Entry<?,?> entry : filters.entrySet()) put(info, infoRow++, Objects.toString(entry.getKey()), entry.getValue());
            }

            if (report.get("tables") instanceof List<?> tables) {
                int index = 0;
                for (Object value : tables) {
                    if (!(value instanceof Map<?,?> table)) continue;
                    String name = Objects.toString(table.get("name"), "Table");
                    Sheet sheet = workbook.createSheet(safeSheet(name, index++));
                    List<?> columns = (List<?>) table.get("columns");
                    List<?> rows = (List<?>) table.get("rows");
                    Row headerRow = sheet.createRow(0);
                    for (int column = 0; column < columns.size(); column++) {
                        Cell cell = headerRow.createCell(column);
                        cell.setCellValue(Objects.toString(columns.get(column)));
                        cell.setCellStyle(header);
                    }
                    for (int rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
                        Row row = sheet.createRow(rowIndex + 1);
                        if (!(rows.get(rowIndex) instanceof Map<?,?> data)) continue;
                        for (int column = 0; column < columns.size(); column++) {
                            String columnName = Objects.toString(columns.get(column));
                            Cell cell = row.createCell(column);
                            Object valueAtCell = data.get(columnName);
                            setCell(cell, valueAtCell);
                            if (valueAtCell instanceof Number && !columnName.toLowerCase(Locale.ROOT).contains("id")) {
                                if (isPercent(columnName)) cell.setCellStyle(percent);
                                else if (isAmount(columnName)) cell.setCellStyle(amount);
                            }
                        }
                    }
                    for (int column = 0; column < columns.size(); column++) {
                        int width = Objects.toString(columns.get(column)).length() * 256 + 768;
                        sheet.setColumnWidth(column, Math.min(50 * 256, Math.max(14 * 256, width)));
                    }
                }
            }
            if (report.get("totals") instanceof Map<?,?> totals) {
                Sheet sheet = workbook.createSheet("Totals");
                int rowIndex = 0;
                for (Map.Entry<?,?> entry : totals.entrySet()) {
                    Row row = sheet.createRow(rowIndex++);
                    row.createCell(0).setCellValue(Objects.toString(entry.getKey()));
                    setCell(row.createCell(1), entry.getValue());
                }
            }
            workbook.write(output);
            workbook.dispose();
            output.flush();
        }
    }

    @SuppressWarnings("deprecation")
    public byte[] pdf(Map<String,Object> report) throws Exception {
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            Document document = new Document(PageSize.A4.rotate(), 30, 30, 42, 36);
            PdfWriter writer = PdfWriter.getInstance(document, output);
            writer.setPageEvent(new PageNumberEvent());
            document.open();
            document.add(new Paragraph(Objects.toString(report.get("title"), "Report"), new Font(Font.HELVETICA, 18, Font.BOLD)));
            document.add(new Paragraph("Generated: " + Objects.toString(report.get("generatedAt"), "")));
            document.add(new Paragraph("Filters: " + Objects.toString(report.get("filters"), "")));
            document.add(Chunk.NEWLINE);

            if (report.get("tables") instanceof List<?> tables) {
                int index = 0;
                for (Object value : tables) {
                    if (!(value instanceof Map<?,?> table)) continue;
                    if (index++ > 0) document.newPage();
                    document.add(new Paragraph(Objects.toString(table.get("name"), "Table"), new Font(Font.HELVETICA, 12, Font.BOLD)));
                    List<?> columns = (List<?>) table.get("columns");
                    List<?> rows = (List<?>) table.get("rows");
                    PdfPTable grid = new PdfPTable(columns.size());
                    grid.setWidthPercentage(100);
                    grid.setHeaderRows(1);
                    grid.setSplitRows(true);
                    for (Object column : columns) {
                        PdfPCell cell = new PdfPCell(new Phrase(Objects.toString(column)));
                        cell.setBackgroundColor(new java.awt.Color(225, 235, 226));
                        grid.addCell(cell);
                    }
                    for (Object item : rows) {
                        if (item instanceof Map<?,?> data) {
                            for (Object column : columns) grid.addCell(Objects.toString(data.get(column), "—"));
                        }
                    }
                    document.add(grid);
                    document.add(Chunk.NEWLINE);
                }
            }
            document.add(new Paragraph("Totals", new Font(Font.HELVETICA, 12, Font.BOLD)));
            if (report.get("totals") instanceof Map<?,?> totals) {
                PdfPTable grid = new PdfPTable(2);
                grid.setWidthPercentage(45);
                for (Map.Entry<?,?> entry : totals.entrySet()) {
                    grid.addCell(Objects.toString(entry.getKey()));
                    grid.addCell(Objects.toString(entry.getValue()));
                }
                document.add(grid);
            }
            document.close();
            return output.toByteArray();
        }
    }

    public byte[] invoicePdf(Map<String,Object> invoice) throws Exception {
        Map<String,Object> report = new LinkedHashMap<>();
        report.put("title", "Invoice " + Objects.toString(invoice.get("invoice_number"), ""));
        report.put("generatedAt", OffsetDateTime.now());
        report.put("filters", Map.of("sender", Objects.toString(invoice.get("senderName"), ""), "recipient", Objects.toString(invoice.get("recipientName"), ""), "periodStart", Objects.toString(invoice.get("period_start"), ""), "periodEnd", Objects.toString(invoice.get("period_end"), ""), "status", Objects.toString(invoice.get("status"), "")));
        List<Map<String,Object>> charges = invoice.get("charges") instanceof List<?> list ? castRows(list) : List.of();
        List<Map<String,Object>> lines = new ArrayList<>();
        for (Map<String,Object> charge : charges) {
            Map<String,Object> line = new LinkedHashMap<>();
            line.put("equipment", charge.get("equipment"));
            line.put("bookingId", charge.get("bookingId"));
            line.put("actualMinutes", charge.get("actualMinutes"));
            line.put("type", charge.get("type"));
            line.put("amount", charge.get("amount"));
            lines.add(line);
        }
        report.put("tables", List.of(Map.of("name", "Charges", "columns", List.of("equipment", "bookingId", "actualMinutes", "type", "amount"), "rows", lines)));
        report.put("totals", Map.of("subtotal", Objects.toString(invoice.get("subtotal"), "0"), "taxRate", Objects.toString(invoice.get("tax_rate"), "0"), "tax", Objects.toString(invoice.get("tax_amount"), "0"), "total", Objects.toString(invoice.get("total_amount"), "0")));
        return pdf(report);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String,Object>> castRows(List<?> values) { return (List<Map<String,Object>>) values; }
    private static void put(Sheet sheet, int index, String key, Object value) { Row row = sheet.createRow(index); row.createCell(0).setCellValue(key); setCell(row.createCell(1), value); }
    private static void setCell(Cell cell, Object value) { if (value == null) cell.setBlank(); else if (value instanceof Number number) cell.setCellValue(number.doubleValue()); else if (value instanceof Boolean bool) cell.setCellValue(bool); else cell.setCellValue(value.toString()); }
    private static boolean isPercent(String column) { String value = column.toLowerCase(Locale.ROOT); return value.contains("percent") || value.contains("percentage") || value.contains("rate") || value.contains("roi"); }
    private static boolean isAmount(String column) { String value = column.toLowerCase(Locale.ROOT); return value.contains("cost") || value.contains("charge") || value.contains("fee") || value.contains("amount") || value.contains("budget"); }
    private static String safeSheet(String name, int index) { String value = name.replaceAll("[\\[\\]*/?:\\\\]", " "); return (value.length() > 25 ? value.substring(0, 25) : value) + " " + index; }
    @SuppressWarnings("deprecation")
    private static final class PageNumberEvent extends PdfPageEventHelper {
        private final Font font = new Font(Font.HELVETICA, 9, Font.NORMAL);
        @Override public void onEndPage(PdfWriter writer, Document document) { ColumnText.showTextAligned(writer.getDirectContent(), Element.ALIGN_CENTER, new Phrase("Page " + writer.getPageNumber(), font), (document.right() + document.left()) / 2, document.bottom() - 18, 0); }
    }
}
