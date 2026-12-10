package com.helper_backend.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.helper_backend.IntegrationTestSupport;

/**
 * A body larger than the cap is refused without being read into memory. Before the cap, twenty 60 MB
 * bodies sent at once to a public endpoint ran the server out of memory.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BodySizeIntegrationTest extends IntegrationTestSupport {

	private static final String CHECK_PHONE = "/api/v1/auth/check-phone";

	@LocalServerPort
	int port;

	private final HttpClient http = HttpClient.newHttpClient();

	private static String json(int bytes) {
		char[] filler = new char[bytes];
		Arrays.fill(filler, 'x');
		return "{\"phone\":\"" + new String(filler) + "\"}";
	}

	private HttpResponse<String> send(HttpRequest.BodyPublisher body) throws Exception {
		return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + CHECK_PHONE))
				.header("Content-Type", "application/json").POST(body).build(), HttpResponse.BodyHandlers.ofString());
	}

	@Test
	void aDeclaredBodyOverTheCapIsRefusedBeforeItIsRead() throws Exception {
		HttpResponse<String> reply = send(HttpRequest.BodyPublishers.ofString(json(2 * 1024 * 1024)));

		assertThat(reply.statusCode()).isEqualTo(413);
		assertThat(reply.body()).contains("\"code\":\"VALIDATION_FAILED\"").contains("too large");
	}

	@Test
	void theRefusalCarriesTheSameCorsHeadersAsAnyOtherReply() throws Exception {
		// "http://localhost" is the allowed origin in the test profile.
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + CHECK_PHONE))
				.header("Content-Type", "application/json").header("Origin", "http://localhost");
		HttpResponse<String> refused = http.send(request.POST(HttpRequest.BodyPublishers.ofString(json(2 * 1024 * 1024)))
				.build(), HttpResponse.BodyHandlers.ofString());
		HttpResponse<String> ordinary = http.send(request.POST(HttpRequest.BodyPublishers.ofString("{\"phone\":\"123\"}"))
				.build(), HttpResponse.BodyHandlers.ofString());

		assertThat(refused.statusCode()).isEqualTo(413);
		assertThat(ordinary.statusCode()).isEqualTo(400);
		assertThat(refused.headers().firstValue("Access-Control-Allow-Origin")).hasValue("http://localhost")
				.isEqualTo(ordinary.headers().firstValue("Access-Control-Allow-Origin"));
		assertThat(refused.headers().firstValue("Access-Control-Expose-Headers"))
				.isEqualTo(ordinary.headers().firstValue("Access-Control-Expose-Headers"));
	}

	@Test
	void aBodyWithoutADeclaredSizeStopsBeingReadAtTheCap() throws Exception {
		byte[] bytes = json(2 * 1024 * 1024).getBytes();
		// An input stream publisher has no length, so the body is sent in chunks.
		HttpResponse<String> reply = send(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(bytes)));

		// Read whole, it would reach validation and fail on the phone number instead.
		assertThat(reply.statusCode()).isEqualTo(400);
		assertThat(reply.body()).contains("Malformed request body").doesNotContain("mobile number");
	}

	@Test
	void ordinaryBodiesAreUntouched() throws Exception {
		HttpResponse<String> reply = send(HttpRequest.BodyPublishers.ofString("{\"phone\":\"123\"}"));

		assertThat(reply.statusCode()).isEqualTo(400);
		assertThat(reply.body()).contains("Enter a valid 10-digit mobile number");
	}

	@Test
	void photoUploadsLargerThanTheJsonCapStillWork() {
		Login worker = newExpert();
		byte[] photo = Arrays.copyOf(PNG, 2 * 1024 * 1024);

		upload("/experts/me/documents/aadhaar", worker, photo).ok();
	}
}
