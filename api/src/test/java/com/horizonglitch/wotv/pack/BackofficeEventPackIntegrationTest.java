package com.horizonglitch.wotv.pack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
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
 * Event pack routes of the backoffice (api-contract-draft/07-backoffice.md). Scheduled events are placed decades
 * ahead, at a random point, so they never meet the events other tests leave in the database. Every event pack a
 * test creates is deleted afterwards.
 */
@SpringBootTest
class BackofficeEventPackIntegrationTest {

	private static final String PASSWORD = "Password123!";
	private static final String BASE = "/api/v1/backoffice/event-packs";

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private JdbcTemplate jdbc;

	private MockMvc mvc;
	private String admin;
	private Instant future;
	private final List<Integer> createdPacks = new ArrayList<>();
	private final List<Long> createdCards = new ArrayList<>();

	@BeforeEach
	void setUp() throws Exception {
		mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
		String username = "e_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
		register(username);
		jdbc.update("update player set role = 'ADMIN' where username = ?", username);
		admin = login(username);
		future = Instant.now().plus(ThreadLocalRandom.current().nextLong(20_000, 300_000), ChronoUnit.DAYS)
				.truncatedTo(ChronoUnit.SECONDS);
	}

	@AfterEach
	void deleteCreated() {
		createdPacks.forEach(id -> jdbc.update("delete from pack_type where id = ?", id));
		createdCards.forEach(id -> jdbc.update("delete from card where id = ?", id));
	}

	@Test
	void onlyAdminsCanUseTheRoutes() throws Exception {
		String username = "e_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
		register(username);
		mvc.perform(get(BASE).header("Authorization", "Bearer " + login(username))).andExpect(status().isForbidden());
		mvc.perform(get(BASE)).andExpect(status().isUnauthorized());
	}

	@Test
	void anEventIsCreatedWithThePriceAndTheOddsOfTheRules() throws Exception {
		long cetargos = cardId("Cetargos");
		long xenopendra = cardId("Xenopendra");
		String body = create("Event: Eclipse", future, future.plus(7, ChronoUnit.DAYS), cetargos, xenopendra)
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.name").value("Event: Eclipse"))
				.andExpect(jsonPath("$.shardCost").value(300))
				.andExpect(jsonPath("$.status").value("SCHEDULED"))
				.andExpect(jsonPath("$.eventCards.length()").value(2))
				.andExpect(jsonPath("$.slots.length()").value(5))
				.andExpect(jsonPath("$.slots[0].odds[0].rarityName").value("Captive"))
				.andExpect(jsonPath("$.slots[0].odds[0].probability").value(70.00))
				.andExpect(jsonPath("$.slots[4].odds.length()").value(4))
				.andExpect(jsonPath("$.slots[4].odds[1].rarityName").value("Champion"))
				.andExpect(jsonPath("$.slots[4].odds[1].probability").value(11.00))
				.andExpect(jsonPath("$.slots[4].odds[3].rarityName").value("Wanderer"))
				.andExpect(jsonPath("$.slots[4].odds[3].probability").value(3.50))
				.andExpect(jsonPath("$.packsOpened").value(0))
				.andReturn().getResponse().getContentAsString();
		int id = remember(body);

		// Every slot adds up to 100, as for the standard pack.
		assertThat(jdbc.queryForList("""
				select sum(probability) from pack_slot_rarity where pack_type_id = ? group by position
				""", java.math.BigDecimal.class, id)).hasSize(5)
				.allSatisfy(total -> assertThat(total).isEqualByComparingTo("100"));
		mvc.perform(get(BASE + "/{id}", id).header("Authorization", bearer())).andExpect(status().isOk())
				.andExpect(jsonPath("$.eventCards[*].name", hasItem("Cetargos")));
		mvc.perform(get(BASE).param("status", "SCHEDULED").header("Authorization", bearer()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items[*].id", hasItem(id)));
	}

	@Test
	void theFieldsAreChecked() throws Exception {
		long basaltaur = cardId("Basaltaur");
		long cetargos = cardId("Cetargos");
		create("", future, future.plus(1, ChronoUnit.DAYS), cetargos)
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fieldErrors[*].code", hasItem("FIELD_REQUIRED")));
		create("Past", Instant.now().minus(1, ChronoUnit.DAYS), future, cetargos)
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fieldErrors[*].code", hasItem("EVENT_START_IN_PAST")));
		create("Window", future, future, cetargos)
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fieldErrors[*].code", hasItem("EVENT_WINDOW_INVALID")));
		create("No cards", future, future.plus(1, ChronoUnit.DAYS))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fieldErrors[*].code", hasItem("EVENT_CARDS_REQUIRED")));
		create("Not a Wanderer", future, future.plus(1, ChronoUnit.DAYS), basaltaur)
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fieldErrors[0].field").value("eventCardIds[0]"))
				.andExpect(jsonPath("$.fieldErrors[0].code").value("EVENT_CARD_NOT_WANDERER"));
		create("Twice", future, future.plus(1, ChronoUnit.DAYS), cetargos, cetargos)
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fieldErrors[0].code").value("EVENT_CARD_DUPLICATED"));
		create("Missing", future, future.plus(1, ChronoUnit.DAYS), 999_999_999L)
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fieldErrors[0].code").value("CARD_NOT_FOUND"));
		long inactive = inactiveWanderer();
		create("Inactive", future, future.plus(1, ChronoUnit.DAYS), inactive)
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fieldErrors[0].code").value("EVENT_CARD_INACTIVE"));
	}

	@Test
	void twoEventsCannotOverlap() throws Exception {
		long cetargos = cardId("Cetargos");
		int first = remember(create("First", future, future.plus(7, ChronoUnit.DAYS), cetargos)
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
		create("Second", future.plus(6, ChronoUnit.DAYS), future.plus(10, ChronoUnit.DAYS), cetargos)
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("EVENT_OVERLAP"))
				.andExpect(jsonPath("$.details.packTypeId").value(first));
		// Back to back is fine: the first ends when the second starts.
		remember(create("Third", future.plus(7, ChronoUnit.DAYS), future.plus(14, ChronoUnit.DAYS), cetargos)
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
		// A cancelled event frees its window.
		mvc.perform(delete(BASE + "/{id}", first).header("Authorization", bearer())).andExpect(status().isNoContent());
		remember(create("Again", future, future.plus(7, ChronoUnit.DAYS), cetargos)
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
	}

	@Test
	void aScheduledEventCanChangeAndBeCancelled() throws Exception {
		int id = remember(create("Draft", future, future.plus(7, ChronoUnit.DAYS), cardId("Cetargos"))
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());

		mvc.perform(put(BASE + "/{id}", id).header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON)
				.content(json("Event: Nebula", future.plus(1, ChronoUnit.DAYS), future.plus(8, ChronoUnit.DAYS),
						cardId("Lykadron"), cardId("Stryxton"))))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.name").value("Event: Nebula"))
				.andExpect(jsonPath("$.eventCards[*].name", hasItem("Lykadron")))
				.andExpect(jsonPath("$.eventCards.length()").value(2));

		mvc.perform(delete(BASE + "/{id}", id).header("Authorization", bearer())).andExpect(status().isNoContent());
		mvc.perform(get(BASE + "/{id}", id).header("Authorization", bearer()))
				.andExpect(jsonPath("$.status").value("CANCELLED"));
		mvc.perform(put(BASE + "/{id}", id).header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\"Back\"}"))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("EVENT_ENDED"));
		// The cancelled event is not in the shop.
		mvc.perform(get("/api/v1/packs/{id}", id).header("Authorization", bearer())).andExpect(status().isNotFound());
	}

	@Test
	void anEventOnSaleCanOnlyChangeItsEnd() throws Exception {
		Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
		int id = eventOnSale(now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS));

		mvc.perform(put(BASE + "/{id}", id).header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\"Renamed\"}"))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("EVENT_ALREADY_STARTED"));
		mvc.perform(delete(BASE + "/{id}", id).header("Authorization", bearer()))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("EVENT_ALREADY_STARTED"));
		mvc.perform(put(BASE + "/{id}", id).header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"availableUntil\":\"%s\"}".formatted(now.minus(2, ChronoUnit.DAYS))))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fieldErrors[0].code").value("EVENT_END_IN_PAST"));

		// "Now" from the browser stops the sale at once.
		mvc.perform(put(BASE + "/{id}", id).header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"availableUntil\":\"%s\"}".formatted(now)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("ENDED"));
		mvc.perform(put(BASE + "/{id}", id).header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"availableUntil\":\"%s\"}".formatted(now.plus(1, ChronoUnit.DAYS))))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("EVENT_ENDED"));
	}

	@Test
	void theStandardPackIsNotAnEventPack() throws Exception {
		int standard = jdbc.queryForObject("select min(id) from pack_type where kind = 'STANDARD'", Integer.class);
		mvc.perform(get(BASE + "/{id}", standard).header("Authorization", bearer()))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("EVENT_PACK_NOT_FOUND"));
	}

	private ResultActions create(String name, Instant from, Instant until, long... cardIds) throws Exception {
		return mvc.perform(post(BASE).header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON)
				.content(json(name, from, until, cardIds)));
	}

	private static String json(String name, Instant from, Instant until, long... cardIds) {
		StringBuilder ids = new StringBuilder();
		for (long id : cardIds) {
			ids.append(ids.isEmpty() ? "" : ",").append(id);
		}
		return """
				{"name":"%s","availableFrom":"%s","availableUntil":"%s","eventCardIds":[%s]}
				""".formatted(name, from, until, ids);
	}

	/** An event already on sale, inserted directly: the API never creates one with a start in the past. */
	private int eventOnSale(Instant from, Instant until) {
		int id = jdbc.queryForObject("""
				insert into pack_type (name, kind, shard_cost, available_from, available_until)
				values (?, 'EVENT', 300, ?, ?) returning id
				""", Integer.class, "On sale " + UUID.randomUUID(), Timestamp.from(from), Timestamp.from(until));
		jdbc.update("insert into event_pack_card (pack_type_id, card_id) values (?, ?)", id, cardId("Cetargos"));
		createdPacks.add(id);
		return id;
	}

	private long inactiveWanderer() {
		long id = jdbc.queryForObject("""
				insert into card (name, faction_id, rarity_id, attack, defense, is_active)
				select ?, f.id, r.id, 16, 16, false from faction f, rarity r
				where f.name = 'Noble Gas' and r.name = 'Wanderer' returning id
				""", Long.class, "Inactive " + UUID.randomUUID());
		createdCards.add(id);
		return id;
	}

	private int remember(String body) {
		int id = JsonPath.read(body, "$.id");
		createdPacks.add(id);
		return id;
	}

	private long cardId(String name) {
		return jdbc.queryForObject("select id from card where name = ?", Long.class, name);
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
}
