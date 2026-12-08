package com.helper_backend.modules.admin.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

class PdfExportTest {

	private static String pdf(String value) {
		return new String(Exporter.pdf("customers", List.of("name"), List.of(Map.of("name", value))),
				StandardCharsets.ISO_8859_1);
	}

	private static String hex(String text) {
		StringBuilder out = new StringBuilder();
		for (char c : text.toCharArray()) {
			out.append(String.format("%04X", (int) c));
		}
		return out.toString();
	}

	@Test
	void hindiAndMarathiAreShapedWithAnEmbeddedFontAndStayCopyable() {
		String marathi = "प्रतीक्षा";
		String out = pdf(marathi);
		assertThat(out).startsWith("%PDF-1.5").contains("/FontFile2", "/Identity-H", "/ActualText <FEFF" + hex(marathi));
		// The page itself, not the compressed font before it.
		assertThat(out.substring(out.lastIndexOf("BT"), out.lastIndexOf("endstream"))).doesNotContain("?");
	}

	/** The short i sign is typed after its consonant but must be drawn before it. */
	@Test
	void vowelSignsAreReorderedByTheLayoutEngine() {
		var matcher = Pattern.compile("1 0 0 1 ([0-9.]+) [0-9.]+ Tm <([0-9A-F]{4})> Tj");
		var shaped = matcher.matcher(pdf("कि"));
		var consonant = matcher.matcher(pdf("क"));
		assertThat(consonant.find()).isTrue();
		assertThat(shaped.find()).isTrue();
		assertThat(shaped.group(2)).isNotEqualTo(consonant.group(2)); // first drawn glyph is the sign
		assertThat(shaped.find()).isTrue();
		assertThat(shaped.group(2)).isEqualTo(consonant.group(2));
	}

	@Test
	void latinReportsCarryNoExtraFontAndUnknownScriptsAreMarked() {
		assertThat(pdf("Asha (Rao) \\ José")).contains("Asha \\(Rao\\) \\\\ Jos\\351").doesNotContain("/FontFile2");
		assertThat(pdf("ಕನ್ನಡ")).contains("?????");
		assertThat(pdf("₹149")).contains("/FontFile2");
	}

	@Test
	void longDevanagariCellsAreShortenedAndStayOnThePage() {
		String out = pdf("क्षत्रिय ".repeat(60));
		assertThat(out).contains("...");
		var positions = Pattern.compile("1 0 0 1 ([0-9.]+) [0-9.]+ Tm").matcher(out);
		while (positions.find()) {
			assertThat(Float.parseFloat(positions.group(1))).isLessThan(842 - 30);
		}
	}
}
