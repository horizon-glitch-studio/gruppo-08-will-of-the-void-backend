package com.horizonglitch.wotv.card;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Card routes of the backoffice (api-contract-draft/07-backoffice.md) on the real catalog of V5. Every card a test
 * creates is deleted afterwards, so the other tests keep seeing the 66 cards of slot 1. The balance checks use Gem:
 * other tests add cards to the elemental factions, so only Gem keeps the 6 cards of slot 1 in every run.
 */
@SpringBootTest
class BackofficeCardIntegrationTest {

	private static final String PASSWORD = "Password123!";
	/** An image of slot 1 in the Gem folder: test cards reuse it, since the backoffice does not upload images. */
	private static final String GEM_IMAGE = "/cards/gem/adamantis";

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private JdbcTemplate jdbc;

	private MockMvc mvc;
	private String admin;
	private final List<Long> created = new ArrayList<>();

	@BeforeEach
	void setUp() throws Exception {
		mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
		String username = uniqueName();
		register(username);
		jdbc.update("update player set role = 'ADMIN' where username = ?", username);
		admin = login(username);
	}

	@AfterEach
	void deleteCreatedCards() {
		for (Long id : created) {
			jdbc.update("delete from starter_deck_card where card_id = ?", id);
			jdbc.update("delete from card where id = ?", id);
		}
	}

	@Test
	void onlyAdminsCanUseTheRoutes() throws Exception {
		String username = uniqueName();
		register(username);
		String user = login(username);
		mvc.perform(get("/api/v1/backoffice/cards").header("Authorization", "Bearer " + user))
				.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
		mvc.perform(get("/api/v1/backoffice/cards")).andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("TOKEN_INVALID"));
	}

	@Test
	void theListShowsTheValuesOnlyTheTeamSees() throws Exception {
		mvc.perform(get("/api/v1/backoffice/cards").param("search", "basaltaur").header("Authorization", bearer()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.totalItems").value(1))
				.andExpect(jsonPath("$.items[0].points").value(20))
				.andExpect(jsonPath("$.items[0].atkShare").value(45.0))
				.andExpect(jsonPath("$.items[0].active").value(true));
		// Gem: Basilith and Emerlynx are both 14/14 (50%); the tie is broken by id.
		mvc.perform(get("/api/v1/backoffice/cards").param("factionId", String.valueOf(factionId("Gem")))
				.param("sort", "atkShare").header("Authorization", bearer()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items[0].name").value("Basilith"))
				.andExpect(jsonPath("$.items[0].atkShare").value(50.0))
				.andExpect(jsonPath("$.items[5].name").value("Adamantis"));
		mvc.perform(get("/api/v1/backoffice/cards").param("sort", "power").header("Authorization", bearer()))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fieldErrors[0].code").value("SORT_INVALID"));
	}

	@Test
	void theBalanceShowsBandsAverageAndCardsOutside() throws Exception {
		mvc.perform(get("/api/v1/backoffice/factions/{id}/balance", factionId("Gem")).header("Authorization", bearer()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.activeCards").value(6))
				.andExpect(jsonPath("$.averageAtkShare").value(45.2))
				.andExpect(jsonPath("$.averageOk").value(true))
				.andExpect(jsonPath("$.bands[2].from").value(25.0))
				.andExpect(jsonPath("$.bands[2].required").value(90))
				.andExpect(jsonPath("$.bands[2].ok").value(true))
				.andExpect(jsonPath("$.outsideCards").isEmpty());
		// Salabladder (8/4, 66.7%) is outside the widest band of Lava.
		mvc.perform(get("/api/v1/backoffice/factions/{id}/balance", factionId("Lava")).header("Authorization", bearer()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.outsideCards[*].name", hasItem("Salabladder")));
		mvc.perform(get("/api/v1/backoffice/factions/999999/balance").header("Authorization", bearer()))
				.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("FACTION_NOT_FOUND"));
	}

	@Test
	void aBalancedCardIsCreated() throws Exception {
		String name = uniqueCardName();
		String body = create(name, "Gem", "Elect", 13, 15, GEM_IMAGE)
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.name").value(name))
				.andExpect(jsonPath("$.imageAlt").value("A test creature."))
				.andExpect(jsonPath("$.faction.name").value("Gem"))
				.andExpect(jsonPath("$.points").value(28))
				.andExpect(jsonPath("$.active").value(true))
				.andReturn().getResponse().getContentAsString();
		long id = remember(body);

		// The new card is in the public catalog at once.
		mvc.perform(get("/api/v1/cards/{id}", id)).andExpect(status().isOk())
				.andExpect(jsonPath("$.attack").value(13));
	}

	@Test
	void aCardThatBreaksTheBalanceIsRefused() throws Exception {
		// 24/4 is 85.7%: one card in seven outside the widest band, so only 85.7% of Gem inside it.
		create(uniqueCardName(), "Gem", "Elect", 24, 4, GEM_IMAGE)
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("CARD_UNBALANCED"))
				.andExpect(jsonPath("$.details.balanceAfter.bands[2].ok").value(false));
	}

	@Test
	void theCardRulesAreCheckedFieldByField() throws Exception {
		create(uniqueCardName(), "Gem", "Elect", 14, 15, GEM_IMAGE)
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fieldErrors[*].code", hasItem("CARD_POINTS_MISMATCH")));
		create(uniqueCardName(), "Gem", "Elect", 0, 28, GEM_IMAGE)
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fieldErrors[*].code", hasItem("CARD_ATTACK_TOO_LOW")));
		create(uniqueCardName(), "Gem", "Soldier", 9, 11, GEM_IMAGE)
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fieldErrors[*].code", hasItem("CARD_FACTION_RARITY_MISMATCH")));
		create(uniqueCardName(), "Lava", "Elect", 14, 14, "/cards/lava/basaltaur")
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fieldErrors[*].code", hasItem("CARD_FACTION_RARITY_MISMATCH")));
		create(uniqueCardName(), "Gem", "Elect", 14, 14, "/cards/gem/nobody")
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fieldErrors[*].code", hasItem("CARD_IMAGE_NOT_FOUND")));
		create(uniqueCardName(), "Gem", "Elect", 14, 14, "/cards/ice/wolfrost")
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fieldErrors[*].code", hasItem("CARD_IMAGE_FACTION_MISMATCH")));
		mvc.perform(post("/api/v1/backoffice/cards").header("Authorization", bearer())
				.contentType(MediaType.APPLICATION_JSON).content("{\"factionId\":%d,\"rarityId\":%d,\"attack\":14,\"defense\":14}"
						.formatted(factionId("Gem"), rarityId("Elect"))))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fieldErrors[*].field", hasItem("name")))
				.andExpect(jsonPath("$.fieldErrors[*].field", hasItem("imageUrl")))
				.andExpect(jsonPath("$.fieldErrors[*].field", hasItem("imageAlt")));
		create("BASALTAUR", "Gem", "Elect", 14, 14, GEM_IMAGE)
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("CARD_NAME_TAKEN"));
	}

	@Test
	void validateReportsTheProblemsWithoutSaving() throws Exception {
		String name = uniqueCardName();
		mvc.perform(post("/api/v1/backoffice/cards/validate").header("Authorization", bearer())
				.contentType(MediaType.APPLICATION_JSON).content(cardJson(null, name, "Gem", "Elect", 24, 4, GEM_IMAGE)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.valid").value(false))
				.andExpect(jsonPath("$.errors[*].code", hasItem("CARD_UNBALANCED")))
				.andExpect(jsonPath("$.balanceAfter.activeCards").value(7))
				.andExpect(jsonPath("$.balanceAfter.bands[2].ok").value(false));
		mvc.perform(post("/api/v1/backoffice/cards/validate").header("Authorization", bearer())
				.contentType(MediaType.APPLICATION_JSON).content(cardJson(null, name, "Gem", "Elect", 13, 15, GEM_IMAGE)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.valid").value(true))
				.andExpect(jsonPath("$.errors").isEmpty());
		assertThat(jdbc.queryForObject("select count(*) from card where name = ?", Integer.class, name)).isZero();
	}

	@Test
	void validationLeavesBalanceNullWhenRarityIsMissingOrUnknown() throws Exception {
		String missingRarity = cardJson(null, uniqueCardName(), "Gem", null, 14, 14, GEM_IMAGE);
		mvc.perform(post("/api/v1/backoffice/cards/validate").header("Authorization", bearer())
				.contentType(MediaType.APPLICATION_JSON).content(missingRarity))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.errors[*].code", hasItem("FIELD_REQUIRED")))
				.andExpect(jsonPath("$.balanceAfter").value(nullValue()));

		String unknownRarity = cardJson(null, uniqueCardName(), "Gem", null, 14, 14, GEM_IMAGE)
				.replace("\"rarityId\":null", "\"rarityId\":999999");
		mvc.perform(post("/api/v1/backoffice/cards/validate").header("Authorization", bearer())
				.contentType(MediaType.APPLICATION_JSON).content(unknownRarity))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.errors[*].code", hasItem("RARITY_NOT_FOUND")))
				.andExpect(jsonPath("$.balanceAfter").value(nullValue()));
	}

	@Test
	void anEditChangesTheValuesButNeverFactionOrRarity() throws Exception {
		long id = remember(create(uniqueCardName(), "Gem", "Elect", 13, 15, GEM_IMAGE)
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
		String renamed = uniqueCardName();

		mvc.perform(put("/api/v1/backoffice/cards/{id}", id).header("Authorization", bearer())
				.contentType(MediaType.APPLICATION_JSON).content(cardJson(null, renamed, null, null, 14, 14, GEM_IMAGE)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.name").value(renamed))
				.andExpect(jsonPath("$.attack").value(14))
				.andExpect(jsonPath("$.defense").value(14));

		mvc.perform(put("/api/v1/backoffice/cards/{id}", id).header("Authorization", bearer())
				.contentType(MediaType.APPLICATION_JSON).content(cardJson(null, renamed, "Noble Gas", "Elect", 14, 14, GEM_IMAGE)))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("CARD_FIELD_LOCKED"));
		mvc.perform(put("/api/v1/backoffice/cards/999999999").header("Authorization", bearer())
				.contentType(MediaType.APPLICATION_JSON).content(cardJson(null, renamed, null, null, 14, 14, GEM_IMAGE)))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("CARD_NOT_FOUND"));
	}

	@Test
	void anInactiveCardLeavesThePublicCatalogAndComesBack() throws Exception {
		long id = remember(create(uniqueCardName(), "Gem", "Elect", 13, 15, GEM_IMAGE)
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());

		mvc.perform(delete("/api/v1/backoffice/cards/{id}/active", id).header("Authorization", bearer()))
				.andExpect(status().isNoContent());
		mvc.perform(get("/api/v1/cards/{id}", id)).andExpect(status().isNotFound());
		mvc.perform(get("/api/v1/backoffice/cards/{id}", id).header("Authorization", bearer()))
				.andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false));

		mvc.perform(put("/api/v1/backoffice/cards/{id}/active", id).header("Authorization", bearer()))
				.andExpect(status().isNoContent());
		mvc.perform(get("/api/v1/cards/{id}", id)).andExpect(status().isOk());
	}

	@Test
	void aCardOfTheStarterDeckCannotBeDeactivated() throws Exception {
		long id = remember(create(uniqueCardName(), "Gem", "Elect", 13, 15, GEM_IMAGE)
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
		jdbc.update("insert into starter_deck_card (card_id, quantity) values (?, 1)", id);

		mvc.perform(delete("/api/v1/backoffice/cards/{id}/active", id).header("Authorization", bearer()))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("CARD_IN_USE"))
				.andExpect(jsonPath("$.details.reasons[0]").value("STARTER_DECK"));
		assertThat(jdbc.queryForObject("select is_active from card where id = ?", Boolean.class, id)).isTrue();
	}

	private ResultActions create(String name, String faction, String rarity, int attack, int defense, String image)
			throws Exception {
		return mvc.perform(post("/api/v1/backoffice/cards").header("Authorization", bearer())
				.contentType(MediaType.APPLICATION_JSON)
				.content(cardJson(null, name, faction, rarity, attack, defense, image)));
	}

	private String cardJson(Long cardId, String name, String faction, String rarity, int attack, int defense,
			String image) {
		return """
				{"cardId":%s,"name":"%s","description":"A card of the tests.","imageUrl":"%s","imageAlt":"A test creature.",
				 "factionId":%s,"rarityId":%s,"attack":%d,"defense":%d}
				""".formatted(cardId, name, image, faction == null ? "null" : factionId(faction),
				rarity == null ? "null" : rarityId(rarity), attack, defense);
	}

	private long remember(String body) {
		long id = ((Number) JsonPath.read(body, "$.id")).longValue();
		created.add(id);
		return id;
	}

	private int factionId(String name) {
		return jdbc.queryForObject("select id from faction where name = ?", Integer.class, name);
	}

	private int rarityId(String name) {
		return jdbc.queryForObject("select id from rarity where name = ?", Integer.class, name);
	}

	private String bearer() {
		return "Bearer " + admin;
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
		return "b_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
	}

	private static String uniqueCardName() {
		return "Testcard " + UUID.randomUUID().toString().substring(0, 8);
	}
}
