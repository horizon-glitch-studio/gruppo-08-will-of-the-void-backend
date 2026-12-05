package com.horizonglitch.wotv.matchmaking;

import com.horizonglitch.wotv.battle.BattleMode;
import com.horizonglitch.wotv.battle.BattleResponses;
import com.horizonglitch.wotv.season.Orbit;
import java.time.Instant;
import java.util.List;

/** Response bodies of the matchmaking routes. */
public final class MatchmakingResponses {

	private MatchmakingResponses() {
	}

	/**
	 * An opponent of the list. {@code trophiesAtGeneration} is informational only (the value saved when the list was
	 * generated); {@code trophies} and {@code orbit} are the opponent's current values, read fresh at request time;
	 * {@code avatar} is the avatar key ({@code null} if none). {@code battleId} is the battle played against them,
	 * and {@code attacked} is true once it is set (MODE-10).
	 */
	public record OpponentView(int position, BattleResponses.PlayerRef opponent, int trophiesAtGeneration,
			int trophies, Orbit orbit, String avatar, boolean attacked, Long battleId) {
	}

	/** {@code refreshAvailableAt} is when the list can be refreshed again (MODE-11). */
	public record OpponentListView(BattleMode mode, Instant generatedAt, Instant refreshAvailableAt,
			List<OpponentView> opponents) {
	}
}
