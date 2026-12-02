package com.horizonglitch.wotv.card;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * ATK shares of the cards of a faction against CARD-06 and CARD-07 (rules/cards-and-rarities.md, parameters.md).
 *
 * <p>The ATK share of a card is its ATK divided by the points of its rarity (CARD-05). The shares must be spread
 * around {@link #CENTER} with at least 60%, 80% and 90% of the cards within 10, 15 and 20 points of it (CARD-06),
 * and their average must be the center, up to a tolerance (CARD-07). Percentages are 0 to 100.
 */
public final class FactionBalance {

	/** ATK_SHARE_CENTER. */
	public static final double CENTER = 45.0;

	/** ATK_SHARE_BAND_60, ATK_SHARE_BAND_80 and ATK_SHARE_BAND_90: half width of the band and required share. */
	public static final List<Band> BANDS = List.of(new Band(10, 60), new Band(15, 80), new Band(20, 90));

	private static final double EPSILON = 1e-9;

	private FactionBalance() {
	}

	/** A band of CARD-06: {@code halfWidth} points around the center must hold {@code required}% of the cards. */
	public record Band(int halfWidth, int required) {

		public double from() {
			return CENTER - halfWidth;
		}

		public double to() {
			return CENTER + halfWidth;
		}

		boolean contains(double share) {
			return share >= from() - EPSILON && share <= to() + EPSILON;
		}
	}

	/** A card as the balance sees it. */
	public record Entry(Long id, String name, int attack, int points) {

		public double share() {
			return attack * 100.0 / points;
		}
	}

	/** Share of the cards inside a band, in percent. */
	public record BandResult(Band band, double actual) {

		public boolean ok() {
			return actual >= band.required() - EPSILON;
		}
	}

	/** The balance of a set of cards. {@code checked} is false when there are too few cards to judge it. */
	public record Result(int cards, double average, boolean averageOk, List<BandResult> bands, List<Entry> outside,
			boolean checked) {

		public boolean ok() {
			return !checked || (averageOk && bands.stream().allMatch(BandResult::ok));
		}

		double distance() {
			return Math.abs(average - CENTER);
		}
	}

	/**
	 * Computes the balance of the given cards. With fewer than {@code minCards} cards the result is not checked
	 * ({@code checked} false): the bands mean nothing on so few cards.
	 */
	public static Result of(List<Entry> entries, double tolerance, int minCards) {
		int count = entries.size();
		double average = count == 0 ? CENTER : entries.stream().mapToDouble(Entry::share).average().orElse(CENTER);
		List<BandResult> bands = new ArrayList<>();
		for (Band band : BANDS) {
			long inside = entries.stream().filter(e -> band.contains(e.share())).count();
			bands.add(new BandResult(band, count == 0 ? 100.0 : inside * 100.0 / count));
		}
		Band widest = BANDS.getLast();
		List<Entry> outside = entries.stream().filter(e -> !widest.contains(e.share()))
				.sorted(Comparator.comparing(Entry::id, Comparator.nullsLast(Comparator.naturalOrder()))).toList();
		boolean averageOk = Math.abs(average - CENTER) <= tolerance + EPSILON;
		return new Result(count, average, averageOk, List.copyOf(bands), outside, count >= minCards);
	}

	/**
	 * True when going from {@code before} to {@code after} makes the faction worse: a rule broken after the change
	 * that was not broken before, or that is broken further. A faction already out of balance can be changed as
	 * long as the change leaves it as it is or brings it closer. When {@code before} was not checked, every rule
	 * must hold after the change.
	 */
	public static boolean isWorse(Result before, Result after) {
		if (!after.checked()) {
			return false;
		}
		boolean compare = before.checked();
		for (int i = 0; i < after.bands().size(); i++) {
			BandResult a = after.bands().get(i);
			if (!a.ok() && (!compare || a.actual() < before.bands().get(i).actual() - EPSILON)) {
				return true;
			}
		}
		return !after.averageOk() && (!compare || after.distance() > before.distance() + EPSILON);
	}
}
