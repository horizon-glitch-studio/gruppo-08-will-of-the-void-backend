package com.horizonglitch.wotv.pack;

import java.time.Instant;
import java.util.List;

/** What the backoffice shows of an event pack. */
public final class BackofficeEventPackResponses {

	private BackofficeEventPackResponses() {
	}

	public record EventCard(Long id, String name) {
	}

	/** {@code slots} has the odds of the 5 slots; {@code packsOpened} counts the packs bought by players. */
	public record EventPackView(Integer id, String name, int shardCost, Instant availableFrom, Instant availableUntil,
			EventStatus status, List<EventCard> eventCards, List<PackResponses.SlotView> slots, long packsOpened) {
	}
}
