package com.horizonglitch.wotv.player;

import com.horizonglitch.wotv.config.AppProperties;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Gives the ADMIN role to the accounts listed in {@code app.admin.usernames} (APP_ADMIN_USERNAMES), at every start
 * (api-contract-draft/07-backoffice.md, Access). No API route gives the role, and no password is ever kept in the
 * configuration: the accounts are registered as usual, then listed here.
 *
 * <p>The role is only given, never taken away: removing a name from the list leaves its role as it is. A Summoner
 * promoted while logged in sees the role from the next login or token refresh, when a new access token is issued.
 */
@Component
public class AdminBootstrap implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);

	private final PlayerRepository players;
	private final List<String> usernames;

	public AdminBootstrap(PlayerRepository players, AppProperties properties) {
		this.players = players;
		this.usernames = properties.admin() == null || properties.admin().usernames() == null ? List.of()
				: properties.admin().usernames();
	}

	@Override
	@Transactional
	public void run(ApplicationArguments args) {
		promote(usernames);
	}

	/** The outcome for each listed name. */
	public record Result(List<String> promoted, List<String> alreadyAdmin, List<String> notFound) {
	}

	/**
	 * Gives the ADMIN role to the active accounts with these usernames, ignoring case, blank names and repetitions.
	 * Names without an active account are logged and skipped: the start never fails because of them.
	 */
	@Transactional
	public Result promote(Collection<String> names) {
		Set<String> wanted = new LinkedHashSet<>();
		for (String name : names) {
			if (name != null && !name.isBlank()) {
				wanted.add(name.trim().toLowerCase(Locale.ROOT));
			}
		}
		List<String> promoted = new ArrayList<>();
		List<String> alreadyAdmin = new ArrayList<>();
		List<String> notFound = new ArrayList<>();
		for (String name : wanted) {
			Player player = players.findActiveByUsername(name).orElse(null);
			if (player == null) {
				notFound.add(name);
			} else if (player.getRole() == PlayerRole.ADMIN) {
				alreadyAdmin.add(player.getUsername());
			} else {
				player.setRole(PlayerRole.ADMIN);
				players.save(player);
				promoted.add(player.getUsername());
			}
		}
		if (!promoted.isEmpty()) {
			log.info("APP_ADMIN_USERNAMES: ADMIN role given to {}", promoted);
		}
		if (!notFound.isEmpty()) {
			log.warn("APP_ADMIN_USERNAMES: no active account named {}; register it, then restart", notFound);
		}
		return new Result(promoted, alreadyAdmin, notFound);
	}
}
