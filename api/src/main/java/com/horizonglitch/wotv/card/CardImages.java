package com.horizonglitch.wotv.card;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

/**
 * The card images of {@code static/cards}: one folder per faction, three widths per card. A card refers to them by
 * {@code imageUrl}, the path without width and extension, such as {@code /cards/lava/basaltaur}.
 */
@Component
public class CardImages {

	/** The widths every card is published in (api-contract-draft/02). */
	public static final List<String> WIDTHS = List.of("320w", "640w", "848w");

	private static final Pattern URL = Pattern.compile("^/cards/([a-z0-9-]+)/([a-z0-9-]+)$");

	private final ResourceLoader resources;

	public CardImages(ResourceLoader resources) {
		this.resources = resources;
	}

	/** The folder of a faction: its name in lower case, spaces as hyphens ({@code Noble Gas} is {@code noble-gas}). */
	public static String folderOf(Faction faction) {
		return faction.getName().toLowerCase(Locale.ROOT).replace(' ', '-');
	}

	/** The folder named in an image URL, if the URL has the expected shape. */
	public static Optional<String> folderIn(String imageUrl) {
		Matcher m = URL.matcher(imageUrl == null ? "" : imageUrl);
		return m.matches() ? Optional.of(m.group(1)) : Optional.empty();
	}

	/** True when the URL has the expected shape and the three widths exist. */
	public boolean exist(String imageUrl) {
		if (folderIn(imageUrl).isEmpty()) {
			return false;
		}
		return WIDTHS.stream()
				.allMatch(w -> resources.getResource("classpath:static" + imageUrl + "-" + w + ".webp").exists());
	}
}
