package com.horizonglitch.wotv.common.mail;

import java.net.URI;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/** Sends plain-text transactional email through Brevo's v3 API. */
public class BrevoEmailSender implements EmailSender {

	private final RestClient restClient;
	private final URI endpoint;
	private final String apiKey;
	private final String from;

	BrevoEmailSender(RestClient.Builder restClientBuilder, URI endpoint, String apiKey, String from) {
		this.restClient = restClientBuilder.build();
		this.endpoint = endpoint;
		this.apiKey = apiKey;
		this.from = from;
	}

	@Override
	public void send(String to, String subject, String body) {
		TransactionalEmail email = new TransactionalEmail(new Mailbox(from), List.of(new Mailbox(to)), subject, body);
		restClient.post()
				.uri(endpoint)
				.header("api-key", apiKey)
				.contentType(MediaType.APPLICATION_JSON)
				.accept(MediaType.APPLICATION_JSON)
				.body(email)
				.retrieve()
				.toBodilessEntity();
	}

	private record Mailbox(String email) {
	}

	private record TransactionalEmail(Mailbox sender, List<Mailbox> to, String subject, String textContent) {
	}
}
