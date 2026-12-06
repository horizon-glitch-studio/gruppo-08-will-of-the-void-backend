package com.horizonglitch.wotv.player;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.horizonglitch.wotv.config.AppProperties;
import com.jayway.jsonpath.JsonPath;
import java.util.Arrays;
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

/** APP_ADMIN_USERNAMES (api-contract-draft/07-backoffice.md, Access): the listed accounts get the ADMIN role. */
@SpringBootTest
class AdminBootstrapIntegrationTest {

	private static final String PASSWORD = "Password123!";

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private AdminBootstrap bootstrap;

	@Autowired
	private AppProperties properties;

	private MockMvc mvc;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
	}

	@Test
	void nobodyIsListedByDefault() {
		assertThat(properties.admin().usernames()).allSatisfy(name -> assertThat(name).isBlank());
	}

	@Test
	void theListedAccountsBecomeAdminsAndCanOpenTheBackoffice() throws Exception {
		String listed = uniqueName();
		String other = uniqueName();
		register(listed);
		register(other);
		String before = login(listed);
		mvc.perform(get("/api/v1/backoffice/cards").header("Authorization", "Bearer " + before))
				.andExpect(status().isForbidden());

		// Case, spaces, blanks and repetitions are ignored; an unknown name is only reported.
		AdminBootstrap.Result result = bootstrap.promote(
				Arrays.asList(" " + listed.toUpperCase() + " ", listed, "", null, "missing_" + listed));
		assertThat(result.promoted()).containsExactly(listed);
		assertThat(result.notFound()).containsExactly("missing_" + listed);
		assertThat(role(listed)).isEqualTo("ADMIN");
		assertThat(role(other)).isEqualTo("USER");

		// The role reaches the token from the next login.
		mvc.perform(get("/api/v1/backoffice/cards").header("Authorization", "Bearer " + login(listed)))
				.andExpect(status().isOk());

		// A second start changes nothing.
		AdminBootstrap.Result again = bootstrap.promote(Arrays.asList(listed));
		assertThat(again.promoted()).isEmpty();
		assertThat(again.alreadyAdmin()).containsExactly(listed);
	}

	@Test
	void aDeletedAccountIsNotPromoted() throws Exception {
		String name = uniqueName();
		register(name);
		jdbc.update("update player set deleted_at = now() where username = ?", name);
		assertThat(bootstrap.promote(Arrays.asList(name)).notFound()).containsExactly(name);
		assertThat(role(name)).isEqualTo("USER");
	}

	private String role(String username) {
		return jdbc.queryForObject("select role from player where username = ?", String.class, username);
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

	private static String uniqueName() {
		return "adm_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
	}
}
