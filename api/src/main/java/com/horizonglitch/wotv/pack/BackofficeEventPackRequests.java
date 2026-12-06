package com.horizonglitch.wotv.pack;

import java.time.Instant;
import java.util.List;

/** Request bodies of the backoffice event pack routes (api-contract-draft/07-backoffice.md). */
public final class BackofficeEventPackRequests {

	private BackofficeEventPackRequests() {
	}

	/**
	 * Create an event pack: every field is required. On an edit, a field left out keeps its value, so an event on
	 * sale can be stopped with {@code {"availableUntil": "<now>"}} alone.
	 */
	public record EventPackInput(String name, Instant availableFrom, Instant availableUntil, List<Long> eventCardIds) {
	}
}
