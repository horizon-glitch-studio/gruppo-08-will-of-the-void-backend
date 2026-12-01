package com.horizonglitch.wotv.starterdeck;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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

/**
 * Verifies that every new Summoner receives the starter deck at registration
 * (30 permanent cards, all factions, no Wanderer, plus a "Starter deck" mazzo).
 */
@SpringBootTest
class StarterDeckIntegrationTest {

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
	void newSummonerReceivesStarterDeckAndDeck() throws Exception {
		String name = "sd_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
		mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
				{"username":"%s","email":"%s@example.com","password":"%s","timezone":"Europe/Rome"}
				""".formatted(name, name, PASSWORD))).andExpect(status().isCreated());

		long playerId = jdbc.queryForObject("select id from player where username = ?", Long.class, name);

		// The player owns exactly the 30 starter deck cards (15 unique cards, quantities per starter_deck_card)
		int totalCopies = jdbc.queryForObject(
			"select coalesce(sum(quantity), 0) from collection_card where player_id = ?", Integer.class, playerId);
		assertThat(totalCopies).isEqualTo(30);

		// No Wanderer in the starter deck
		int wandererCopies = jdbc.queryForObject(
			"select coalesce(sum(quantity), 0) from collection_card cc join card c on cc.card_id = c.id "
			+ "join rarity r on c.rarity_id = r.id where cc.player_id = ? and r.name = 'Wanderer'",
			Integer.class, playerId);
		assertThat(wandererCopies).isZero();

		// The "Starter deck" deck exists and is VALID
		String token = login(name);
		mvc.perform(get("/api/v1/users/me/decks").header("Authorization", "Bearer " + token))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.length()").value(1))
			.andExpect(jsonPath("$[0].name").value("Starter deck"))
			.andExpect(jsonPath("$[0].status").value("VALID"))
			.andExpect(jsonPath("$[0].totalCards").value(30));
	}

	private String login(String name) throws Exception {
		String body = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
			.content("{\"identifier\":\"" + name + "\",\"password\":\"" + PASSWORD + "\"}"))
			.andReturn().getResponse().getContentAsString();
		return JsonPath.read(body, "$.accessToken");
	}
}