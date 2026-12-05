package com.horizonglitch.wotv.common.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

import java.net.URI;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

class BrevoEmailSenderTest {

	private static final URI ENDPOINT = URI.create("https://api.brevo.test/v3/smtp/email");

	@Test
	void keepsLoggingSenderForLocalDevelopmentWhenBrevoIsNotConfigured() {
		EmailSender sender = new EmailSenderConfiguration().emailSender("", "");

		assertThat(sender).isInstanceOf(LoggingEmailSender.class);
	}

	@Test
	void requiresBothBrevoSettings() {
		assertThatThrownBy(() -> new EmailSenderConfiguration()
				.emailSender("test-api-key", ""))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void selectsBrevoWhenBothSettingsAreConfigured() {
		EmailSender sender = new EmailSenderConfiguration()
				.emailSender("test-api-key", "verified@example.com");

		assertThat(sender).isInstanceOf(BrevoEmailSender.class);
	}

	@Test
	void sendsTransactionalEmailWithBrevoApiKey() {
		RestClient.Builder builder = RestClient.builder();
		MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
		BrevoEmailSender sender = new BrevoEmailSender(builder, ENDPOINT, "test-api-key", "verified@example.com");
		server.expect(requestTo(ENDPOINT))
				.andExpect(method(HttpMethod.POST))
				.andExpect(header("api-key", "test-api-key"))
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
				.andExpect(content().json("""
						{
						  "sender": { "email": "verified@example.com" },
						  "to": [{ "email": "player@example.com" }],
						  "subject": "Verify your email",
						  "textContent": "Open this link to verify your email."
						}
						"""))
				.andRespond(withStatus(HttpStatus.CREATED));

		sender.send("player@example.com", "Verify your email", "Open this link to verify your email.");

		server.verify();
	}

	@Test
	void surfacesBrevoRejections() {
		RestClient.Builder builder = RestClient.builder();
		MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
		BrevoEmailSender sender = new BrevoEmailSender(builder, ENDPOINT, "test-api-key", "verified@example.com");
		server.expect(requestTo(ENDPOINT))
				.andRespond(withStatus(HttpStatus.UNAUTHORIZED));

		assertThatThrownBy(() -> sender.send("player@example.com", "Verify your email", "Link"))
				.isInstanceOf(RestClientResponseException.class);
	}
}
