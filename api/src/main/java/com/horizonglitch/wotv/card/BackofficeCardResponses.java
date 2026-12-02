package com.horizonglitch.wotv.card;

import com.horizonglitch.wotv.common.ApiError;
import java.time.Instant;
import java.util.List;

/** What the backoffice shows of the catalog: the player card plus the values only the team sees (CARD-04). */
public final class BackofficeCardResponses {

	private BackofficeCardResponses() {
	}

	/** {@code points} is ATK + DEF of the rarity; {@code atkShare} the ATK share in percent, one decimal. */
	public record CardView(Long id, String name, String description, String imageUrl, String imageAlt,
			CatalogResponses.FactionView faction, CatalogResponses.RarityView rarity, int attack, int defense,
			int points, double atkShare, boolean active, Instant updatedAt) {

		public static CardView of(Card card) {
			int points = card.getRarity().getTotalPoints();
			return new CardView(card.getId(), card.getName(), card.getDescription(), card.getImageUrl(),
					card.getImageAlt(), CatalogResponses.FactionView.of(card.getFaction()),
					CatalogResponses.RarityView.of(card.getRarity()), card.getAttack(), card.getDefense(), points,
					round(card.getAttack() * 100.0 / points), card.isActive(), card.getUpdatedAt());
		}
	}

	public record BandView(double from, double to, int required, double actual, boolean ok) {

		static BandView of(FactionBalance.BandResult band) {
			return new BandView(band.band().from(), band.band().to(), band.band().required(), round(band.actual()),
					band.ok());
		}
	}

	public record OutsideCard(Long id, String name, double atkShare) {
	}

	/**
	 * Balance of a faction (CARD-06, CARD-07). {@code checked} is false when the faction has too few active cards
	 * to be checked.
	 */
	public record BalanceView(CatalogResponses.FactionView faction, int activeCards, double averageAtkShare,
			boolean averageOk, List<BandView> bands, List<OutsideCard> outsideCards, boolean checked) {

		static BalanceView of(Faction faction, FactionBalance.Result result) {
			return new BalanceView(CatalogResponses.FactionView.of(faction), result.cards(), round(result.average()),
					result.averageOk(), result.bands().stream().map(BandView::of).toList(),
					result.outside().stream().map(e -> new OutsideCard(e.id(), e.name(), round(e.share()))).toList(),
					result.checked());
		}
	}

	/** Result of {@code POST /backoffice/cards/validate}; {@code balanceAfter} is empty when the faction is unknown. */
	public record ValidationView(boolean valid, List<ApiError.FieldErrorItem> errors, BalanceView balanceAfter) {
	}

	static double round(double value) {
		return Math.round(value * 10.0) / 10.0;
	}
}
