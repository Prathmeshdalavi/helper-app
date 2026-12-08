package com.helper_backend.modules.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import com.helper_backend.IntegrationTestSupport;

/** The seeded catalogue must be exactly the one the customer app defines. Reads the app, never edits it. */
class AppCatalogueConsistencyTest extends IntegrationTestSupport {

	private static final Path APP = Path.of("../mobile/customer_app/lib/features/services/data/demo_services.dart");

	private static final Pattern SERVICE = Pattern.compile(
			"title: '([^']+)',\\s*tagline: '([^']+)',.*?price: (\\d+),\\s*originalPrice: (\\d+)", Pattern.DOTALL);

	@Test
	void categoriesNamesAndPricesMatchTheCustomerApp() throws IOException {
		assumeTrue(Files.exists(APP), "customer app not checked out");
		List<String> app = new ArrayList<>();
		Matcher m = SERVICE.matcher(Files.readString(APP, StandardCharsets.UTF_8));
		while (m.find()) {
			app.add(m.group(1) + " | " + m.group(2) + " | " + m.group(3) + " | " + m.group(4));
		}
		assertThat(app).hasSize(8);

		List<String> seeded = jdbc.queryForList("select title || ' | ' || tagline || ' | ' || price_paise / 100 "
				+ "|| ' | ' || original_price_paise / 100 from service_categories where active "
				+ "and slug in ('cooking','cleaning','baby','pets','elder','laundry','full-day','monthly') "
				+ "order by display_order", String.class);
		assertThat(seeded).containsExactlyElementsOf(app);
	}
}
