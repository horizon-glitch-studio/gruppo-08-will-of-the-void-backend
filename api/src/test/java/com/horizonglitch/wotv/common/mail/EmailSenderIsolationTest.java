package com.horizonglitch.wotv.common.mail;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class EmailSenderIsolationTest {

	@Autowired
	private EmailSender emailSender;

	@Test
	void usesTheLoggingSenderForIntegrationTests() {
		assertThat(emailSender).isInstanceOf(LoggingEmailSender.class);
	}
}
