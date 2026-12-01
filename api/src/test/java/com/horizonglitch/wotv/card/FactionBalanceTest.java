package com.horizonglitch.wotv.card;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** CARD-06 and CARD-07 on plain numbers, without the database. */
class FactionBalanceTest {

	private static final double TOLERANCE = 1.0;
	private static final int MIN_CARDS = 5;

	@Test
	void aBalancedFactionPassesEveryRule() {
		// 45% for every card: average on the center, every card inside every band.
		List<FactionBalance.Entry> cards = List.of(card(1, 9, 20), card(2, 9, 20), card(3, 9, 20), card(4, 9, 20),
				card(5, 9, 20));
		FactionBalance.Result result = FactionBalance.of(cards, TOLERANCE, MIN_CARDS);
		assertThat(result.ok()).isTrue();
		assertThat(result.average()).isEqualTo(45.0);
		assertThat(result.bands()).allSatisfy(b -> assertThat(b.actual()).isEqualTo(100.0));
		assertThat(result.outside()).isEmpty();
	}

	@Test
	void theBandsAndTheOutsideCardsAreComputedOnTheShares() {
		// The Lava cards of slot 1: Salabladder 8/4 (66.7%) is outside the widest band.
		List<FactionBalance.Entry> lava = lava();
		FactionBalance.Result result = FactionBalance.of(lava, TOLERANCE, MIN_CARDS);
		assertThat(result.cards()).isEqualTo(9);
		assertThat(result.average()).isCloseTo(47.6, org.assertj.core.data.Offset.offset(0.05));
		assertThat(result.averageOk()).isFalse();
		assertThat(result.bands()).extracting(FactionBalance.BandResult::ok).containsExactly(true, true, false);
		assertThat(result.outside()).extracting(FactionBalance.Entry::name).containsExactly("Salabladder");
	}

	@Test
	void aChangeThatBringsAnUnbalancedFactionCloserIsAccepted() {
		FactionBalance.Result before = FactionBalance.of(lava(), TOLERANCE, MIN_CARDS);
		List<FactionBalance.Entry> after = new ArrayList<>(lava());
		after.add(card(10, 9, 20)); // 45%: the widest band reaches 90% and the average gets closer
		assertThat(FactionBalance.isWorse(before, FactionBalance.of(after, TOLERANCE, MIN_CARDS))).isFalse();
	}

	@Test
	void aChangeThatMovesAnUnbalancedFactionFurtherIsRefused() {
		FactionBalance.Result before = FactionBalance.of(lava(), TOLERANCE, MIN_CARDS);
		List<FactionBalance.Entry> after = new ArrayList<>(lava());
		after.add(card(10, 10, 12)); // 83%: one more card outside the widest band
		assertThat(FactionBalance.isWorse(before, FactionBalance.of(after, TOLERANCE, MIN_CARDS))).isTrue();
	}

	@Test
	void aChangeThatBreaksABalancedFactionIsRefused() {
		List<FactionBalance.Entry> balanced = List.of(card(1, 9, 20), card(2, 9, 20), card(3, 9, 20),
				card(4, 9, 20), card(5, 9, 20));
		FactionBalance.Result before = FactionBalance.of(balanced, TOLERANCE, MIN_CARDS);
		List<FactionBalance.Entry> after = new ArrayList<>(balanced.subList(1, 5));
		after.add(card(1, 11, 20)); // 55%: inside the bands, but the average moves 2 points from the center
		assertThat(FactionBalance.isWorse(before, FactionBalance.of(after, TOLERANCE, MIN_CARDS))).isTrue();
	}

	@Test
	void aFactionWithFewCardsIsNotChecked() {
		FactionBalance.Result few = FactionBalance.of(List.of(card(1, 11, 12), card(2, 1, 12)), TOLERANCE, MIN_CARDS);
		assertThat(few.checked()).isFalse();
		assertThat(few.ok()).isTrue();
		assertThat(FactionBalance.isWorse(FactionBalance.of(List.of(), TOLERANCE, MIN_CARDS), few)).isFalse();
	}

	private static List<FactionBalance.Entry> lava() {
		return List.of(card(1, 8, 12, "Salabladder"), card(2, 5, 12), card(3, 4, 12), card(4, 9, 16), card(5, 7, 16),
				card(6, 6, 16), card(7, 10, 20), card(8, 9, 20), card(9, 13, 24));
	}

	private static FactionBalance.Entry card(long id, int attack, int points) {
		return card(id, attack, points, "Card " + id);
	}

	private static FactionBalance.Entry card(long id, int attack, int points, String name) {
		return new FactionBalance.Entry(id, name, attack, points);
	}
}
