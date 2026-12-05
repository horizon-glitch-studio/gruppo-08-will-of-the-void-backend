package com.horizonglitch.wotv.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.horizonglitch.wotv.common.mail.EmailSender;
import com.horizonglitch.wotv.player.Player;
import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
class PlayerLockConcurrencyIntegrationTest {

	private static final String PASSWORD = "Password123!";

	@TestConfiguration
	static class MailConfig {
		@Bean
		@Primary
		RecordingEmailSender recordingEmailSender() {
			return new RecordingEmailSender();
		}
	}

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private EmailSender emailSender;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@PersistenceContext
	private EntityManager entityManager;

	private MockMvc mvc;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
	}

	@Test
	void verifiesEmailAfterConcurrentPlayerUpdate() throws Exception {
		PlayerAccount account = registerPlayer();
		String token = recorder().lastToken(account.email(), "Verify");

		int response = runAgainstConcurrentPlayerUpdate(account.id(), () -> mvc.perform(post("/api/v1/auth/verify-email")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"token\":\"" + token + "\"}"))
				.andReturn().getResponse().getStatus());

		assertThat(response).isEqualTo(204);
		assertThat(jdbc.queryForObject("select email_verified_at is not null from player where id = ?",
				Boolean.class, account.id())).isTrue();
		mvc.perform(post("/api/v1/auth/verify-email")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"token\":\"" + token + "\"}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("ACTION_TOKEN_INVALID"));
	}

	@Test
	void acceptsFriendRequestAfterConcurrentPlayerUpdate() throws Exception {
		PlayerAccount requester = registerPlayer();
		PlayerAccount addressee = registerPlayer();
		String accessToken = login(addressee.username());
		long friendshipId = jdbc.queryForObject("""
				insert into friendship (requester_id, addressee_id, status, created_at)
				values (?, ?, 'PENDING', now())
				returning id
				""", Long.class, requester.id(), addressee.id());

		int response = runAgainstConcurrentPlayerUpdate(addressee.id(), () -> mvc.perform(post(
				"/api/v1/friend-requests/" + friendshipId + "/accept")
				.header("Authorization", "Bearer " + accessToken))
				.andReturn().getResponse().getStatus());

		assertThat(response).isEqualTo(200);
		assertThat(jdbc.queryForObject("select status from friendship where id = ?", String.class, friendshipId))
				.isEqualTo("ACCEPTED");
		mvc.perform(post("/api/v1/friend-requests/" + friendshipId + "/accept")
				.header("Authorization", "Bearer " + accessToken))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("FRIEND_REQUEST_NOT_PENDING"));
	}

	private int runAgainstConcurrentPlayerUpdate(long playerId, Callable<Integer> request) throws Exception {
		CountDownLatch updateFlushed = new CountDownLatch(1);
		CountDownLatch commitUpdate = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(2);
		Future<?> update = executor.submit(() -> new TransactionTemplate(transactionManager)
				.executeWithoutResult(status -> {
					Player player = entityManager.find(Player.class, playerId, LockModeType.PESSIMISTIC_WRITE);
					player.setTimezone("Europe/London");
					entityManager.flush();
					updateFlushed.countDown();
					await(commitUpdate, "Timed out waiting to commit the concurrent player update");
				}));
		Future<Integer> response = null;
		try {
			assertThat(updateFlushed.await(30, TimeUnit.SECONDS)).isTrue();
			response = executor.submit(request);
			awaitPlayerLockWait(response);
			commitUpdate.countDown();
			update.get(30, TimeUnit.SECONDS);
			return response.get(30, TimeUnit.SECONDS);
		} finally {
			commitUpdate.countDown();
			executor.shutdown();
			if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
				executor.shutdownNow();
			}
		}
	}

	private void awaitPlayerLockWait(Future<Integer> response) throws Exception {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
		while (System.nanoTime() < deadline) {
			Integer waiting = jdbc.queryForObject("""
					select count(*)
					from pg_stat_activity
					where datname = current_database()
					  and pid <> pg_backend_pid()
					  and state = 'active'
					  and wait_event_type = 'Lock'
					  and query ilike '%from player%'
					  and query ilike '%update%'
					""", Integer.class);
			if (waiting != null && waiting > 0) {
				return;
			}
			if (response.isDone()) {
				throw new AssertionError("The request completed before waiting for the player row lock with status "
						+ response.get(1, TimeUnit.SECONDS));
			}
			Thread.sleep(25);
		}
		throw new AssertionError("The request did not wait for the concurrent player row lock");
	}

	private static void await(CountDownLatch latch, String message) {
		try {
			if (!latch.await(30, TimeUnit.SECONDS)) {
				throw new IllegalStateException(message);
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(message, e);
		}
	}

	private PlayerAccount registerPlayer() throws Exception {
		String username = "c_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
		String email = username + "@example.com";
		mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
				{"username":"%s","email":"%s","password":"%s","timezone":"Europe/Rome"}
				""".formatted(username, email, PASSWORD)))
				.andExpect(result -> assertThat(result.getResponse().getStatus()).isEqualTo(201));
		long id = jdbc.queryForObject("select id from player where username = ?", Long.class, username);
		return new PlayerAccount(id, username, email);
	}

	private String login(String username) throws Exception {
		String body = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
				{"identifier":"%s","password":"%s"}
				""".formatted(username, PASSWORD)))
				.andReturn().getResponse().getContentAsString();
		return JsonPath.read(body, "$.accessToken");
	}

	private RecordingEmailSender recorder() {
		return (RecordingEmailSender) emailSender;
	}

	private record PlayerAccount(long id, String username, String email) {
	}
}
