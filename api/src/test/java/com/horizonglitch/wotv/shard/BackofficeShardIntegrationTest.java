package com.horizonglitch.wotv.shard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
class BackofficeShardIntegrationTest {

	private static final String PASSWORD = "Password123!";

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private JdbcTemplate jdbc;

	private MockMvc mvc;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
	}

	@Test
	void onlyAdminsCanGrantShardsAndGrantIsRecorded() throws Exception {
		String username = uniqueName();
		register(username);
		String userToken = login(username);

		mvc.perform(post(grantPath(username)).header("Authorization", "Bearer " + userToken)
				.contentType(MediaType.APPLICATION_JSON).content("{\"amount\":30000}"))
				.andExpect(status().isForbidden());
		mvc.perform(post(grantPath(username)).contentType(MediaType.APPLICATION_JSON).content("{\"amount\":30000}"))
				.andExpect(status().isUnauthorized());

		jdbc.update("update player set role = 'ADMIN' where username = ?", username);
		String adminToken = login(username);
		int balanceBefore = balance(username);
		assertThat(balanceBefore).isEqualTo(300000);

		mvc.perform(post(grantPath(username)).header("Authorization", "Bearer " + adminToken)
				.contentType(MediaType.APPLICATION_JSON).content("{\"amount\":30000}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.username").value(username))
				.andExpect(jsonPath("$.amount").value(30000))
				.andExpect(jsonPath("$.shardBalance").value(balanceBefore + 30000));

		assertThat(balance(username)).isEqualTo(balanceBefore + 30000);
		assertThat(jdbc.queryForObject("""
				select count(*) from shard_transaction st join player p on p.id = st.player_id
				where p.username = ? and st.reason = 'ADMIN_GRANT' and st.amount = 30000
				""", Integer.class, username)).isEqualTo(1);
		assertThat(jdbc.queryForObject("""
				select count(*) from shard_transaction st join player p on p.id = st.player_id
				where p.username = ? and st.reason = 'ADMIN_REFILL' and st.amount > 0
				""", Integer.class, username)).isPositive();
	}

	@Test
	void rejectsInvalidAmountsAndMissingPlayers() throws Exception {
		String username = uniqueName();
		register(username);
		jdbc.update("update player set role = 'ADMIN' where username = ?", username);
		String adminToken = login(username);

		mvc.perform(post(grantPath(username)).header("Authorization", "Bearer " + adminToken)
				.contentType(MediaType.APPLICATION_JSON).content("{\"amount\":0}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fieldErrors[0].field").value("amount"));
		mvc.perform(post(grantPath("missing_" + username)).header("Authorization", "Bearer " + adminToken)
				.contentType(MediaType.APPLICATION_JSON).content("{\"amount\":30000}"))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("PLAYER_NOT_FOUND"));
	}

	private void register(String username) throws Exception {
		mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
				{"username":"%s","email":"%s@example.com","password":"%s","timezone":"Europe/Rome"}
				""".formatted(username, username, PASSWORD))).andExpect(status().isCreated());
	}

	private String login(String username) throws Exception {
		String body = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
				{"identifier":"%s","password":"%s"}
				""".formatted(username, PASSWORD))).andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		return JsonPath.read(body, "$.accessToken");
	}

	private int balance(String username) {
		return jdbc.queryForObject("select shard_balance from player where username = ?", Integer.class, username);
	}

	private static String grantPath(String username) {
		return "/api/v1/backoffice/players/" + username + "/shards";
	}

	private static String uniqueName() {
		return "a_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
	}
}
