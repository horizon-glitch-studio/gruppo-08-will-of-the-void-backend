package com.horizonglitch.wotv.card;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * The seeded cards follow the rules (cards-and-rarities.md, decks.md) and point to the images of static/cards.
 * Other tests may add cards without an image, so every query filters on {@code image_url}.
 */
@SpringBootTest
class CardSetTest {

	private static final Path STATIC = Path.of("src", "main", "resources", "static");
	private static final String SEEDED_CARDS = "image_url like '/cards/%'";

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private WebApplicationContext context;

	private MockMvc mvc;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context).build();
	}

	@Test
	void oneHundredCardsSplitByFactionAndRarity() {
		List<Map<String, Object>> groups = jdbc.queryForList("""
				select f.name as faction, r.name as rarity, count(*) as cards
				from card c
				join faction f on f.id = c.faction_id
				join rarity r on r.id = c.rarity_id
				where c.%s
				group by f.name, r.name
				""".formatted(SEEDED_CARDS));
		assertThat(groups.stream().mapToLong(g -> ((Number) g.get("cards")).longValue()).sum()).isEqualTo(100);
		for (String faction : List.of("Lava", "Electro", "Radio", "Ice", "Metal", "Matte")) {
			assertThat(count(groups, faction, "Captive")).as(faction).isEqualTo(5);
			assertThat(count(groups, faction, "Conscript")).as(faction).isEqualTo(4);
			assertThat(count(groups, faction, "Soldier")).as(faction).isEqualTo(3);
			assertThat(count(groups, faction, "Champion")).as(faction).isEqualTo(2);
		}
		assertThat(count(groups, "Gem", "Elect")).isEqualTo(8);
		assertThat(count(groups, "Noble Gas", "Wanderer")).isEqualTo(8);
	}

	@Test
	void attackPlusDefenseEqualsThePointsOfTheRarity() {
		List<String> wrong = jdbc.queryForList("""
				select c.name from card c join rarity r on r.id = c.rarity_id
				where c.%s and (c.attack + c.defense <> r.total_points or c.attack < 1 or c.defense < 1)
				""".formatted(SEEDED_CARDS), String.class);
		assertThat(wrong).isEmpty();
	}

	@Test
	void everyCardHasAnAlternativeTextAndItsThreeImages() {
		List<Map<String, Object>> cards = jdbc.queryForList(
				"select name, image_url, image_alt from card where " + SEEDED_CARDS);
		assertThat(cards).hasSize(100).allSatisfy(card -> {
			assertThat((String) card.get("image_alt")).as("alt of %s", card.get("name")).isNotBlank();
			for (String width : List.of("320w", "640w", "848w")) {
				Path file = STATIC.resolve(card.get("image_url").toString().substring(1) + "-" + width + ".webp");
				assertThat(Files.isRegularFile(file)).as(file.toString()).isTrue();
			}
		});
	}

	@Test
	void theCatalogReturnsImageUrlAndImageAlt() throws Exception {
		long id = jdbc.queryForObject("select id from card where name = 'Basaltaur'", Long.class);
		String alt = jdbc.queryForObject("select image_alt from card where id = ?", String.class, id);
		mvc.perform(get("/api/v1/cards/{id}", id))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.imageUrl").value("/cards/lava/basaltaur"))
				.andExpect(jsonPath("$.imageAlt").value(alt));
	}

	private static int count(List<Map<String, Object>> groups, String faction, String rarity) {
		return groups.stream()
				.filter(g -> g.get("faction").equals(faction) && g.get("rarity").equals(rarity))
				.mapToInt(g -> ((Number) g.get("cards")).intValue())
				.sum();
	}
}
