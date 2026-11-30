package com.horizonglitch.wotv.shard;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/** Request bodies of the Shard routes. */
public final class ShardRequests {

	private ShardRequests() {
	}

	public record AdminGrant(@NotNull(message = "FIELD_REQUIRED") @Positive(message = "AMOUNT_INVALID") Integer amount) {
	}
}
