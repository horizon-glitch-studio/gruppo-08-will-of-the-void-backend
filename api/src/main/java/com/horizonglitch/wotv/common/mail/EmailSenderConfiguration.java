package com.horizonglitch.wotv.common.mail;

import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

@Configuration
public class EmailSenderConfiguration {

	private static final URI BREVO_SEND_EMAIL_URI = URI.create("https://api.brevo.com/v3/smtp/email");

	@Bean
	EmailSender emailSender(@Value("${brevo.api-key:${BREVO_API_KEY:}}") String apiKey,
			@Value("${mail.from:${MAIL_FROM:}}") String from) {
		boolean hasApiKey = !apiKey.isBlank();
		boolean hasFrom = !from.isBlank();
		if (hasApiKey != hasFrom) {
			throw new IllegalStateException("BREVO_API_KEY and MAIL_FROM must both be configured.");
		}
		if (!hasApiKey) {
			return new LoggingEmailSender();
		}
		return new BrevoEmailSender(RestClient.builder(), BREVO_SEND_EMAIL_URI, apiKey.trim(), from.trim());
	}
}
