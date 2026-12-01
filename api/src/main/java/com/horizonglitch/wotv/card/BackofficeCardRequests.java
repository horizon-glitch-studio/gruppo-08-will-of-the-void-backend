package com.horizonglitch.wotv.card;

/**
 * Request bodies of the backoffice card routes (api-contract-draft/07-backoffice.md). The fields are checked by
 * {@link BackofficeCardService}, so that {@code /validate} can report every problem without saving.
 */
public final class BackofficeCardRequests {

	private BackofficeCardRequests() {
	}

	/** Create or edit a card. On an edit, {@code factionId} and {@code rarityId} may be left out. */
	public record CardInput(String name, String description, String imageUrl, String imageAlt, Integer factionId,
			Integer rarityId, Integer attack, Integer defense) {
	}

	/** A card to check: {@code cardId} is set to check an edit, empty to check a new card. */
	public record ValidateInput(Long cardId, String name, String description, String imageUrl, String imageAlt,
			Integer factionId, Integer rarityId, Integer attack, Integer defense) {

		CardInput card() {
			return new CardInput(name, description, imageUrl, imageAlt, factionId, rarityId, attack, defense);
		}
	}
}
