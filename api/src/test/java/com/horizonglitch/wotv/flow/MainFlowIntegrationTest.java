package com.horizonglitch.wotv.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.horizonglitch.wotv.auth.RecordingEmailSender;
import com.horizonglitch.wotv.config.AppProperties;
import com.jayway.jsonpath.JsonPath;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * The main flow of a new Summoner, end to end and only through the public API, as the frontend would call it:
 * registration, email verification, login and token refresh, pack opening, deck building, friendship and a
 * Friend battle with its result, replay and history (issue #29). It uses the real schema with the cards and the
 * starter deck of the migrations; no row is written by hand.
 */
@SpringBootTest
class MainFlowIntegrationTest {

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
	private RecordingEmailSender emails;

	@Autowired
	private AppProperties properties;

	private MockMvc mvc;

	/** A logged-in Summoner: the tokens change at every refresh. */
	private static final class Summoner {
		final String username;
		final String email;
		String accessToken;
		String refreshToken;

		Summoner(String username) {
			this.username = username;
			this.email = username + "@example.com";
		}
	}

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
	}

	@Test
	void aNewSummonerRegistersOpensAPackBuildsADeckAndPlaysAFriendBattle() throws Exception {
		// 1. Registration, email verification and login
		Summoner alice = new Summoner(uniqueName());
		Summoner bob = new Summoner(uniqueName());
		int dailyBonus = signUp(alice);
		signUp(bob);

		int expectedBalance = properties.economy().dailyBonus()
				* (properties.economy().registrationBonusMultiplier() + properties.economy().emailBonusMultiplier())
				+ dailyBonus;
		authed(get("/api/v1/users/me"), alice).andExpect(status().isOk())
				.andExpect(jsonPath("$.username").value(alice.username))
				.andExpect(jsonPath("$.emailVerified").value(true))
				.andExpect(jsonPath("$.shardBalance").value(expectedBalance));

		// The access token expires after 15 minutes: the refresh token gives a new pair and is used only once
		String usedRefreshToken = alice.refreshToken;
		refresh(alice);
		mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON)
				.content("{\"refreshToken\":\"" + usedRefreshToken + "\"}"))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("TOKEN_INVALID"));

		// 2. Pack: buy and open the standard pack of V2 with the Shards of the bonuses (other tests add their own
		// STANDARD packs to the shared database, so it is found by name)
		String packs = body(authed(get("/api/v1/packs"), alice).andExpect(status().isOk()));
		List<Map<String, Object>> standard = JsonPath.read(packs,
				"$[?(@.kind == 'STANDARD' && @.name == 'Standard pack')]");
		assertThat(standard).hasSize(1);
		int packId = ((Number) standard.getFirst().get("id")).intValue();
		int packCost = ((Number) standard.getFirst().get("shardCost")).intValue();
		assertThat(expectedBalance).isGreaterThanOrEqualTo(packCost);

		String opening = body(authed(post("/api/v1/packs/" + packId + "/open"), alice)
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.shardsSpent").value(packCost))
				.andExpect(jsonPath("$.shardBalance").value(expectedBalance - packCost)));
		List<Integer> drawnIds = JsonPath.read(opening, "$.cards[*].card.id");
		List<Integer> drawnQuantities = JsonPath.read(opening, "$.cards[*].quantity");
		assertThat(drawnQuantities.stream().mapToInt(Integer::intValue).sum()).isEqualTo(5);
		long openingId = ((Number) JsonPath.read(opening, "$.id")).longValue();

		for (int i = 0; i < drawnIds.size(); i++) {
			authed(get("/api/v1/users/me/collection/" + drawnIds.get(i)), alice).andExpect(status().isOk())
					.andExpect(jsonPath("$.quantity").value(greaterThanOrEqualTo(drawnQuantities.get(i))));
		}
		authed(get("/api/v1/users/me/pack-openings"), alice).andExpect(status().isOk())
				.andExpect(jsonPath("$.totalItems").value(1))
				.andExpect(jsonPath("$.items[0].id").value(openingId));

		// 3. Deck: Alice saves an attack deck with the cards she owns, Bob picks his defense deck
		String aliceDecks = body(authed(get("/api/v1/users/me/decks"), alice).andExpect(status().isOk()));
		List<Map<String, Object>> starter = JsonPath.read(aliceDecks, "$[?(@.name == 'Starter deck')]");
		assertThat(starter).hasSize(1);
		String cards = cardsJson(aliceDecks, ((Number) starter.getFirst().get("id")).longValue());

		authed(post("/api/v1/users/me/decks/validate").contentType(MediaType.APPLICATION_JSON)
				.content("{\"cards\":" + cards + "}"), alice).andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("VALID"))
				.andExpect(jsonPath("$.totalCards").value(30));
		long attackDeck = id(authed(post("/api/v1/users/me/decks").contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\"Attack\",\"cards\":" + cards + "}"), alice)
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.status").value("VALID")));

		String bobDecks = body(authed(get("/api/v1/users/me/decks"), bob).andExpect(status().isOk()));
		List<Integer> bobStarter = JsonPath.read(bobDecks, "$[?(@.name == 'Starter deck')].id");
		long defenseDeck = bobStarter.getFirst();
		authed(put("/api/v1/users/me/decks/" + defenseDeck + "/defense"), bob).andExpect(status().isOk());
		authed(get("/api/v1/users/me/decks/" + defenseDeck), bob).andExpect(status().isOk())
				.andExpect(jsonPath("$.isDefenseDeck").value(true));

		// 4. Friendship: a Friend battle needs an accepted friendship
		long friendshipId = ((Number) JsonPath.read(body(authed(post("/api/v1/friend-requests")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"username\":\"" + bob.username + "\"}"), alice)
				.andExpect(status().isCreated())), "$.friendshipId")).longValue();
		assertThat(notificationTypes(bob)).contains("FRIEND_REQUEST_RECEIVED");
		authed(post("/api/v1/friend-requests/" + friendshipId + "/accept"), bob).andExpect(status().isOk());
		authed(get("/api/v1/friends"), alice).andExpect(status().isOk())
				.andExpect(jsonPath("$.items[?(@.username == '" + bob.username + "')]").isNotEmpty());

		// 5. Friend battle: Bob defends automatically with his defense deck, so the match is played at once
		String battle = body(authed(post("/api/v1/battles/friend").contentType(MediaType.APPLICATION_JSON)
				.content("{\"opponentUsername\":\"" + bob.username + "\",\"deckId\":" + attackDeck + "}"), alice)
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.mode").value("FRIEND"))
				.andExpect(jsonPath("$.status").value("PLAYED"))
				.andExpect(jsonPath("$.challenger.username").value(alice.username))
				.andExpect(jsonPath("$.opponent.username").value(bob.username)));
		long battleId = ((Number) JsonPath.read(battle, "$.id")).longValue();
		String outcome = JsonPath.read(battle, "$.outcome");
		int challengerEnergy = JsonPath.read(battle, "$.challengerEnergy");
		int opponentEnergy = JsonPath.read(battle, "$.opponentEnergy");
		assertThat(outcome).isEqualTo(challengerEnergy > opponentEnergy ? "CHALLENGER_WIN"
				: challengerEnergy < opponentEnergy ? "OPPONENT_WIN" : "DRAW");

		// Result: the same for both Summoners; a Friend battle moves no trophies
		for (Summoner viewer : List.of(alice, bob)) {
			authed(get("/api/v1/battles/" + battleId + "/result"), viewer).andExpect(status().isOk())
					.andExpect(jsonPath("$.outcome").value(outcome))
					.andExpect(jsonPath("$.challenger.energy").value(challengerEnergy))
					.andExpect(jsonPath("$.opponent.energy").value(opponentEnergy))
					.andExpect(jsonPath("$.winThreshold").value(properties.battles().winThresholdFriend()))
					.andExpect(jsonPath("$.challenger.trophiesDelta").doesNotExist());
		}
		authed(get("/api/v1/users/me"), alice).andExpect(jsonPath("$.trophies").value(0));

		// Replay: a valid battle viewer document with the same final Energy
		String replay = body(authed(get("/api/v1/battles/" + battleId + "/replay"), bob).andExpect(status().isOk()));
		JsonSchema schema = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012)
				.getSchema(Files.readString(Path.of("..", "docs", "battle-viewer", "battle-viewer.schema.json")));
		assertThat(schema.validate(new ObjectMapper().readTree(replay))).isEmpty();
		assertThat(JsonPath.<Integer>read(replay, "$.result.finalEnergyBySide.A")).isEqualTo(challengerEnergy);
		assertThat(JsonPath.<Integer>read(replay, "$.result.finalEnergyBySide.B")).isEqualTo(opponentEnergy);

		// History and notification
		for (Summoner viewer : List.of(alice, bob)) {
			authed(get("/api/v1/users/me/battles"), viewer).andExpect(status().isOk())
					.andExpect(jsonPath("$.totalItems").value(1))
					.andExpect(jsonPath("$.items[0].id").value(battleId));
		}
		assertThat(notificationTypes(bob)).contains("ATTACK_RECEIVED");
	}

	/** Registers, verifies the email from the link sent and logs in. Returns the daily bonus of the login. */
	private int signUp(Summoner summoner) throws Exception {
		mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
				{"username":"%s","email":"%s","password":"%s","timezone":"Europe/Rome"}
				""".formatted(summoner.username, summoner.email, PASSWORD)))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.emailVerified").value(false));

		String token = emails.lastToken(summoner.email, "Verify");
		mvc.perform(post("/api/v1/auth/verify-email").contentType(MediaType.APPLICATION_JSON)
				.content("{\"token\":\"" + token + "\"}")).andExpect(status().isNoContent());

		String login = body(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("{\"identifier\":\"" + summoner.username + "\",\"password\":\"" + PASSWORD + "\"}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.tokenType").value("Bearer"))
				.andExpect(jsonPath("$.player.emailVerified").value(true)));
		summoner.accessToken = JsonPath.read(login, "$.accessToken");
		summoner.refreshToken = JsonPath.read(login, "$.refreshToken");
		return JsonPath.read(login, "$.dailyBonus.amount");
	}

	private void refresh(Summoner summoner) throws Exception {
		String tokens = body(mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON)
				.content("{\"refreshToken\":\"" + summoner.refreshToken + "\"}"))
				.andExpect(status().isOk()));
		summoner.accessToken = JsonPath.read(tokens, "$.accessToken");
		summoner.refreshToken = JsonPath.read(tokens, "$.refreshToken");
	}

	/** The card list of a deck, in the body format of the deck routes. */
	private static String cardsJson(String decks, long deckId) {
		List<Map<String, Object>> cards = JsonPath.read(decks, "$[?(@.id == " + deckId + ")].cards[*]");
		return cards.stream().map(c -> {
			Number cardId = (Number) ((Map<?, ?>) c.get("card")).get("id");
			return "{\"cardId\":" + cardId + ",\"quantity\":" + c.get("quantity") + "}";
		}).collect(Collectors.joining(",", "[", "]"));
	}

	private List<String> notificationTypes(Summoner summoner) throws Exception {
		return JsonPath.read(body(authed(get("/api/v1/users/me/notifications"), summoner)
				.andExpect(status().isOk())), "$.items[*].type");
	}

	private ResultActions authed(MockHttpServletRequestBuilder request, Summoner summoner) throws Exception {
		return mvc.perform(request.header("Authorization", "Bearer " + summoner.accessToken));
	}

	private static String body(ResultActions result) throws Exception {
		return result.andReturn().getResponse().getContentAsString();
	}

	private static long id(ResultActions result) throws Exception {
		return ((Number) JsonPath.read(body(result), "$.id")).longValue();
	}

	private static String uniqueName() {
		return "f_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
	}
}
