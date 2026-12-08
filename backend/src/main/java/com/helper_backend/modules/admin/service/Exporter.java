package com.helper_backend.modules.admin.service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Tables as CSV, Excel (a minimal .xlsx) or PDF, without extra libraries. The PDF uses a built-in
 * font, so characters outside Latin script print as "?"; CSV and Excel keep them.
 */
public final class Exporter {

	private Exporter() {
	}

	public static byte[] csv(List<String> columns, List<Map<String, Object>> rows) {
		StringBuilder out = new StringBuilder().append((char) 0xFEFF);
		line(out, columns.stream().map(c -> (Object) c).toList());
		rows.forEach(row -> line(out, columns.stream().map(row::get).toList()));
		return out.toString().getBytes(StandardCharsets.UTF_8);
	}

	private static void line(StringBuilder out, List<Object> values) {
		for (int i = 0; i < values.size(); i++) {
			Object value = values.get(i);
			String text = text(value);
			// A spreadsheet would run text starting like this as a formula.
			if (!(value instanceof Number) && !text.isEmpty() && "=+-@\t\r".indexOf(text.charAt(0)) >= 0) {
				text = "'" + text;
			}
			if (text.contains(",") || text.contains("\"") || text.contains("\n") || text.contains("\r")) {
				text = "\"" + text.replace("\"", "\"\"") + "\"";
			}
			out.append(i == 0 ? "" : ",").append(text);
		}
		out.append("\r\n");
	}

	public static byte[] xlsx(List<String> columns, List<Map<String, Object>> rows) {
		StringBuilder sheet = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
				+ "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>");
		row(sheet, columns.stream().map(c -> (Object) c).toList());
		rows.forEach(r -> row(sheet, columns.stream().map(r::get).toList()));
		sheet.append("</sheetData></worksheet>");
		String office = "application/vnd.openxmlformats-officedocument.spreadsheetml.";
		String rels = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
		String pkg = "http://schemas.openxmlformats.org/package/2006/";
		try (ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
			try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
				entry(zip, "[Content_Types].xml", "<Types xmlns=\"" + pkg + "content-types\">"
						+ "<Default Extension=\"rels\" "
						+ "ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
						+ "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
						+ "<Override PartName=\"/xl/workbook.xml\" ContentType=\"" + office + "sheet.main+xml\"/>"
						+ "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"" + office
						+ "worksheet+xml\"/></Types>");
				entry(zip, "_rels/.rels", "<Relationships xmlns=\"" + pkg + "relationships\"><Relationship Id=\"rId1\" "
						+ "Type=\"" + rels + "/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>");
				entry(zip, "xl/workbook.xml",
						"<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\""
								+ rels + "\"><sheets><sheet name=\"Report\" sheetId=\"1\" r:id=\"rId1\"/></sheets>"
								+ "</workbook>");
				entry(zip, "xl/_rels/workbook.xml.rels", "<Relationships xmlns=\"" + pkg + "relationships\">"
						+ "<Relationship Id=\"rId1\" Type=\"" + rels + "/worksheet\" Target=\"worksheets/sheet1.xml\"/>"
						+ "</Relationships>");
				entry(zip, "xl/worksheets/sheet1.xml", sheet.toString());
			}
			return bytes.toByteArray();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private static void row(StringBuilder sheet, List<Object> values) {
		sheet.append("<row>");
		for (Object value : values) {
			if (value instanceof Number) {
				sheet.append("<c><v>").append(text(value)).append("</v></c>");
			} else {
				sheet.append("<c t=\"inlineStr\"><is><t xml:space=\"preserve\">")
						.append(text(value).replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]", "").replace("&", "&amp;")
								.replace("<", "&lt;").replace(">", "&gt;"))
						.append("</t></is></c>");
			}
		}
		sheet.append("</row>");
	}

	private static void entry(ZipOutputStream zip, String name, String content) throws IOException {
		zip.putNextEntry(new ZipEntry(name));
		zip.write(content.getBytes(StandardCharsets.UTF_8));
		zip.closeEntry();
	}

	/** Landscape A4, one record per block of "column: value" lines, so wide tables stay readable. */
	public static byte[] pdf(String title, List<String> columns, List<Map<String, Object>> rows) {
		List<String> lines = new ArrayList<>();
		lines.add(title + " (" + rows.size() + " records)");
		for (Map<String, Object> row : rows) {
			lines.add("");
			StringBuilder line = new StringBuilder();
			for (String column : columns) {
				String cell = column + ": " + text(row.get(column)).replaceAll("\\s+", " ");
				cell = cell.length() > 130 ? cell.substring(0, 127) + "..." : cell;
				if (line.length() > 0 && line.length() + cell.length() + 3 > 135) {
					lines.add(line.toString());
					line.setLength(0);
				}
				line.append(line.length() == 0 ? "" : " | ").append(cell);
			}
			lines.add(line.toString());
		}
		return pages(lines);
	}

	private static byte[] pages(List<String> lines) {
		int perPage = 50;
		int count = Math.max(1, (lines.size() + perPage - 1) / perPage);
		StringBuilder kids = new StringBuilder();
		for (int p = 0; p < count; p++) {
			kids.append(4 + p * 2).append(" 0 R ");
		}
		List<String> objects = new ArrayList<>();
		objects.add("<< /Type /Catalog /Pages 2 0 R >>");
		objects.add("<< /Type /Pages /Kids [" + kids + "] /Count " + count + " >>");
		objects.add("<< /Type /Font /Subtype /Type1 /BaseFont /Courier /Encoding /WinAnsiEncoding >>");
		for (int p = 0; p < count; p++) {
			StringBuilder body = new StringBuilder("BT /F1 9 Tf 11 TL 30 565 Td\n");
			for (String line : lines.subList(p * perPage, Math.min(lines.size(), (p + 1) * perPage))) {
				body.append('(').append(line.replaceAll("[^\\x20-\\x7E]", "?").replace("\\", "\\\\")
						.replace("(", "\\(").replace(")", "\\)")).append(") Tj T*\n");
			}
			body.append("ET");
			objects.add("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 842 595] /Resources << /Font << /F1 3 0 R >> >> "
					+ "/Contents " + (5 + p * 2) + " 0 R >>");
			objects.add("<< /Length " + body.length() + " >>\nstream\n" + body + "\nendstream");
		}
		StringBuilder out = new StringBuilder("%PDF-1.4\n");
		List<Integer> offsets = new ArrayList<>();
		for (int i = 0; i < objects.size(); i++) {
			offsets.add(out.length());
			out.append(i + 1).append(" 0 obj\n").append(objects.get(i)).append("\nendobj\n");
		}
		int xref = out.length();
		out.append("xref\n0 ").append(objects.size() + 1).append("\n0000000000 65535 f \n");
		offsets.forEach(o -> out.append(String.format("%010d 00000 n \n", o)));
		out.append("trailer\n<< /Size ").append(objects.size() + 1).append(" /Root 1 0 R >>\nstartxref\n").append(xref)
				.append("\n%%EOF");
		return out.toString().getBytes(StandardCharsets.US_ASCII);
	}

	private static String text(Object value) {
		if (value == null) {
			return "";
		}
		return value instanceof BigDecimal d ? d.toPlainString() : String.valueOf(value);
	}
}
