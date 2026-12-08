package com.helper_backend.modules.admin.service;

import java.awt.Font;
import java.awt.FontFormatException;
import java.awt.font.FontRenderContext;
import java.awt.font.GlyphVector;
import java.awt.geom.Point2D;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.DeflaterOutputStream;

/**
 * Lines of text as a landscape A4 PDF. Latin text uses the built-in Courier. Devanagari (Hindi, Marathi)
 * is shaped by the JDK's own layout engine, so vowel signs and joined consonants land where they belong,
 * and drawn with the bundled Noto Sans Devanagari (SIL Open Font License), embedded in the file. The
 * original text travels along as ActualText so it can still be copied and searched. Other scripts print "?".
 */
final class PdfPages {

	private static final Charset LATIN = Charset.forName("windows-1252");
	private static final float SIZE = 9;
	/** Courier is 600 units wide for every character. */
	private static final float COURIER = SIZE * 0.6f;
	private static final float LEFT = 30;
	private static final float TOP = 565;
	private static final float WIDTH = 842 - 2 * LEFT;
	private static final FontRenderContext METRICS = new FontRenderContext(null, true, true);

	private PdfPages() {
	}

	/** Loaded on first use only: reports without Devanagari never touch the font machinery. */
	private static final class Devanagari {
		static final byte[] FILE = load();
		static final Font FONT = font();

		private static byte[] load() {
			try (InputStream in = PdfPages.class.getResourceAsStream("/fonts/NotoSansDevanagari-Regular.ttf")) {
				return in.readAllBytes();
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		}

		private static Font font() {
			try {
				return Font.createFont(Font.TRUETYPE_FONT, new ByteArrayInputStream(FILE)).deriveFont(1000f);
			} catch (FontFormatException e) {
				throw new IllegalStateException("The bundled Devanagari font cannot be read", e);
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		}
	}

	static boolean isDevanagari(int c) {
		return (c >= 0x0900 && c <= 0x097F) || (c >= 0xA8E0 && c <= 0xA8FF) || (c >= 0x1CD0 && c <= 0x1CFF)
				|| c == 0x200C || c == 0x200D || c == 0x20B9; // joiners, and the rupee sign Courier lacks
	}

	static byte[] write(List<String> lines) {
		boolean tall = lines.stream().anyMatch(l -> l.codePoints().anyMatch(PdfPages::isDevanagari));
		float leading = tall ? 13 : 11; // Devanagari marks reach above and below the line
		int perPage = tall ? 42 : 50;
		Map<Integer, Integer> used = new TreeMap<>();
		List<String> contents = new ArrayList<>();
		for (int from = 0; from < Math.max(1, lines.size()); from += perPage) {
			StringBuilder body = new StringBuilder("BT\n");
			float y = TOP;
			for (String line : lines.subList(from, Math.min(lines.size(), from + perPage))) {
				draw(body, line, y, used);
				y -= leading;
			}
			contents.add(body.append("ET").toString());
		}
		return assemble(contents, used);
	}

	private record Run(String text, boolean devanagari, GlyphVector glyphs, float width) {
	}

	private static List<Run> runs(String line) {
		List<Run> runs = new ArrayList<>();
		int start = 0;
		while (start < line.length()) {
			boolean devanagari = isDevanagari(line.codePointAt(start));
			int end = start;
			while (end < line.length() && isDevanagari(line.codePointAt(end)) == devanagari) {
				end += Character.charCount(line.codePointAt(end));
			}
			String text = line.substring(start, end);
			if (devanagari) {
				char[] chars = text.toCharArray();
				GlyphVector glyphs = Devanagari.FONT.layoutGlyphVector(METRICS, chars, 0, chars.length,
						Font.LAYOUT_LEFT_TO_RIGHT);
				float width = (float) glyphs.getGlyphPosition(glyphs.getNumGlyphs()).getX() * SIZE / 1000;
				runs.add(new Run(text, true, glyphs, width));
			} else {
				runs.add(new Run(text, false, null, text.codePointCount(0, text.length()) * COURIER));
			}
			start = end;
		}
		return runs;
	}

	private static void draw(StringBuilder body, String line, float y, Map<Integer, Integer> used) {
		List<Run> runs = runs(line);
		double total = runs.stream().mapToDouble(Run::width).sum();
		float scale = total > WIDTH ? (float) (WIDTH / total) : 1; // a very wide line shrinks instead of running off
		float x = LEFT;
		for (Run run : runs) {
			if (run.devanagari()) {
				shaped(body, run, x, y, scale, used);
			} else {
				body.append("/F1 ").append(number(SIZE * scale)).append(" Tf 1 0 0 1 ").append(number(x)).append(' ')
						.append(number(y)).append(" Tm (").append(latin(run.text())).append(") Tj\n");
			}
			x += run.width() * scale;
		}
	}

	private static void shaped(StringBuilder body, Run run, float x, float y, float scale,
			Map<Integer, Integer> used) {
		body.append("/Span << /ActualText <FEFF");
		for (char c : run.text().toCharArray()) {
			body.append(String.format("%04X", (int) c));
		}
		body.append("> >> BDC\n/F2 ").append(number(SIZE * scale)).append(" Tf\n");
		GlyphVector glyphs = run.glyphs();
		for (int i = 0; i < glyphs.getNumGlyphs(); i++) {
			int glyph = glyphs.getGlyphCode(i);
			if (glyph >= Devanagari.FONT.getNumGlyphs()) {
				continue; // placeholders the layout engine leaves where characters merged
			}
			used.putIfAbsent(glyph, Math.round(glyphs.getGlyphMetrics(i).getAdvanceX()));
			Point2D at = glyphs.getGlyphPosition(i);
			body.append("1 0 0 1 ").append(number(x + (float) at.getX() * SIZE * scale / 1000)).append(' ')
					.append(number(y - (float) at.getY() * SIZE * scale / 1000)).append(" Tm <")
					.append(String.format("%04X", glyph)).append("> Tj\n");
		}
		body.append("EMC\n");
	}

	private static String number(float value) {
		return String.format(Locale.ROOT, "%.2f", value);
	}

	/** A PDF string literal in the Courier encoding; what it cannot show becomes "?". */
	private static String latin(String text) {
		StringBuilder out = new StringBuilder();
		text.codePoints().forEach(c -> {
			String one = new String(Character.toChars(c));
			int b = c >= 32 && LATIN.newEncoder().canEncode(one) ? one.getBytes(LATIN)[0] & 0xFF : '?';
			if (b == '(' || b == ')' || b == '\\') {
				out.append('\\').append((char) b);
			} else if (b < 127) {
				out.append((char) b);
			} else {
				out.append('\\').append(String.format("%03o", b));
			}
		});
		return out.toString();
	}

	private static byte[] assemble(List<String> contents, Map<Integer, Integer> used) {
		boolean devanagari = !used.isEmpty();
		int firstPage = devanagari ? 8 : 4;
		StringBuilder kids = new StringBuilder();
		for (int p = 0; p < contents.size(); p++) {
			kids.append(firstPage + p * 2).append(" 0 R ");
		}
		List<byte[]> objects = new ArrayList<>();
		objects.add(ascii("<< /Type /Catalog /Pages 2 0 R >>"));
		objects.add(ascii("<< /Type /Pages /Kids [" + kids + "] /Count " + contents.size() + " >>"));
		objects.add(ascii("<< /Type /Font /Subtype /Type1 /BaseFont /Courier /Encoding /WinAnsiEncoding >>"));
		if (devanagari) {
			StringBuilder widths = new StringBuilder();
			used.forEach((glyph, width) -> widths.append(glyph).append(" [").append(width).append("] "));
			objects.add(ascii("<< /Type /Font /Subtype /Type0 /BaseFont /NotoSansDevanagari /Encoding /Identity-H "
					+ "/DescendantFonts [5 0 R] >>"));
			objects.add(ascii("<< /Type /Font /Subtype /CIDFontType2 /BaseFont /NotoSansDevanagari /CIDSystemInfo "
					+ "<< /Registry (Adobe) /Ordering (Identity) /Supplement 0 >> /FontDescriptor 6 0 R "
					+ "/CIDToGIDMap /Identity /W [" + widths + "] >>"));
			objects.add(ascii("<< /Type /FontDescriptor /FontName /NotoSansDevanagari /Flags 4 "
					+ "/FontBBox [-600 -600 1600 1200] /ItalicAngle 0 /Ascent 930 /Descent -400 /CapHeight 700 "
					+ "/StemV 80 /FontFile2 7 0 R >>"));
			objects.add(stream("/Filter /FlateDecode /Length1 " + Devanagari.FILE.length, deflate(Devanagari.FILE)));
		}
		String fonts = devanagari ? "/F1 3 0 R /F2 4 0 R" : "/F1 3 0 R";
		for (int p = 0; p < contents.size(); p++) {
			objects.add(ascii("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 842 595] /Resources << /Font << " + fonts
					+ " >> >> /Contents " + (firstPage + 1 + p * 2) + " 0 R >>"));
			objects.add(stream("", ascii(contents.get(p))));
		}

		ByteArrayOutputStream out = new ByteArrayOutputStream();
		out.writeBytes(ascii("%PDF-1.5\n"));
		List<Integer> offsets = new ArrayList<>();
		for (int i = 0; i < objects.size(); i++) {
			offsets.add(out.size());
			out.writeBytes(ascii((i + 1) + " 0 obj\n"));
			out.writeBytes(objects.get(i));
			out.writeBytes(ascii("\nendobj\n"));
		}
		int xref = out.size();
		StringBuilder tail = new StringBuilder("xref\n0 ").append(objects.size() + 1).append("\n0000000000 65535 f \n");
		offsets.forEach(o -> tail.append(String.format("%010d 00000 n \n", o)));
		tail.append("trailer\n<< /Size ").append(objects.size() + 1).append(" /Root 1 0 R >>\nstartxref\n").append(xref)
				.append("\n%%EOF");
		out.writeBytes(ascii(tail.toString()));
		return out.toByteArray();
	}

	private static byte[] ascii(String text) {
		return text.getBytes(StandardCharsets.US_ASCII);
	}

	private static byte[] stream(String entries, byte[] data) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		out.writeBytes(ascii("<< " + entries + " /Length " + data.length + " >>\nstream\n"));
		out.writeBytes(data);
		out.writeBytes(ascii("\nendstream"));
		return out.toByteArray();
	}

	private static byte[] deflate(byte[] data) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		try (DeflaterOutputStream deflater = new DeflaterOutputStream(out)) {
			deflater.write(data);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		return out.toByteArray();
	}

	/** Run inside the built image by the container check: fails when the runtime cannot shape the font. */
	public static void main(String[] args) {
		byte[] pdf = write(List.of("किर्ती प्रतीक्षा ऱ्हाणे ₹149"));
		if (pdf.length < 20_000 || runs("कि").get(0).glyphs().getNumGlyphs() != 2) {
			throw new IllegalStateException("Devanagari PDF export does not work in this runtime");
		}
		System.out.println("Devanagari PDF export works: " + pdf.length + " bytes");
	}
}
