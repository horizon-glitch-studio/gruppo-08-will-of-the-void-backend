package com.horizonglitch.wotv.pack;

import java.time.Instant;

/** Where an event pack is in its life, computed from its window and from {@code pack_type.is_active}. */
public enum EventStatus {
	SCHEDULED, ON_SALE, ENDED, CANCELLED;

	/** An inactive event pack was cancelled before its start; otherwise the window decides. */
	public static EventStatus of(PackType pack, Instant now) {
		if (!pack.isActive()) {
			return CANCELLED;
		}
		if (now.isBefore(pack.getAvailableFrom())) {
			return SCHEDULED;
		}
		return now.isBefore(pack.getAvailableUntil()) ? ON_SALE : ENDED;
	}
}
