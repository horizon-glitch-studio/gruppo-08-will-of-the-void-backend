package com.horizonglitch.wotv.collection;

import com.horizonglitch.wotv.card.Card;
import com.horizonglitch.wotv.card.StarterDeckCard;
import com.horizonglitch.wotv.common.ApiException;
import com.horizonglitch.wotv.common.PageResponse;
import com.horizonglitch.wotv.common.Paging;
import com.horizonglitch.wotv.player.Player;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The cards on board each Summoner's ship, and the departed Wanderers. */
@Service
public class CollectionService {

	private final CollectionCardRepository collection;
	private final MemoryArchiveRepository archive;
	private final Clock clock;

	public CollectionService(CollectionCardRepository collection, MemoryArchiveRepository archive, Clock clock) {
		this.collection = collection;
		this.archive = archive;
		this.clock = clock;
	}

	/** Gives a new Summoner the cards of the starter deck, which are permanent. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void addStarterCards(Player player, List<StarterDeckCard> starterDeck) {
		for (StarterDeckCard starter : starterDeck) {
			CollectionCard card = new CollectionCard();
			card.setPlayer(player);
			card.setCard(starter.getCard());
			card.setQuantity(starter.getQuantity());
			card.setAcquiredAt(clock.instant());
			collection.save(card);
		}
	}

	/**
	 * The player's cards, by card id. With {@code availableInDeck} = true only the cards that can be played:
	 * a Wanderer whose time has ended is left out even before it is moved to the archive.
	 */
	@Transactional(readOnly = true)
	public PageResponse<CollectionResponses.Item> list(long playerId, Integer factionId, Integer rarityId,
			Boolean availableInDeck, Integer page, Integer size) {
		Specification<CollectionCard> spec = collectionFilter(playerId, factionId, rarityId);
		if (Boolean.TRUE.equals(availableInDeck)) {
			Instant now = clock.instant();
			spec = spec.and((root, query, cb) -> cb.or(cb.isNull(root.get("expiresAt")),
					cb.greaterThan(root.get("expiresAt"), now)));
		}
		return PageResponse.of(collection.findAll(spec, Paging.of(page, size, Sort.by("card.id"))),
				CollectionResponses.Item::of);
	}

	/** The other player's tradeable cards; unlike the private collection response, this omits ownership dates. */
	@Transactional(readOnly = true)
	public PageResponse<CollectionResponses.TradeableItem> listTradeable(long playerId, Integer factionId,
			Integer rarityId, Integer page, Integer size) {
		Specification<CollectionCard> spec = collectionFilter(playerId, factionId, rarityId)
				.and((root, query, cb) -> cb.isTrue(root.get("card").get("rarity").get("tradeable")));
		return PageResponse.of(collection.findAll(spec, Paging.of(page, size, Sort.by("card.id"))),
				CollectionResponses.TradeableItem::of);
	}

	private static Specification<CollectionCard> collectionFilter(long playerId, Integer factionId,
			Integer rarityId) {
		Specification<CollectionCard> spec = (root, query, cb) -> cb.equal(root.get("player").get("id"), playerId);
		if (factionId != null) {
			spec = spec.and((root, query, cb) -> cb.equal(root.get("card").get("faction").get("id"), factionId));
		}
		if (rarityId != null) {
			spec = spec.and((root, query, cb) -> cb.equal(root.get("card").get("rarity").get("id"), rarityId));
		}
		return spec;
	}

	@Transactional(readOnly = true)
	public CollectionResponses.Item get(long playerId, long cardId) {
		return collection.findById_PlayerIdAndId_CardId(playerId, cardId).map(CollectionResponses.Item::of)
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "CARD_NOT_FOUND",
						"The card is not in the collection."));
	}

	/** Departed Wanderers, the most recent first. */
	@Transactional(readOnly = true)
	public PageResponse<CollectionResponses.ArchiveItem> archive(long playerId, Integer page, Integer size) {
		return PageResponse.of(archive.findByPlayer_Id(playerId,
				Paging.of(page, size, Sort.by(Sort.Direction.DESC, "departedAt").and(Sort.by("id")))),
				CollectionResponses.ArchiveItem::of);
	}

	/**
	 * Adds the cards drawn from a pack. A permanent card adds copies. A card with a limited stay (a Wanderer) is
	 * always one copy: still on board, its stay is extended (CARD-13); not on board, it arrives with a full period
	 * (CARD-14), and a stay already ended but not archived yet is archived first.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Map<Long, Added> addFromPack(Player player, Map<Card, Integer> drawnCards) {
		if (drawnCards.isEmpty()) {
			return Map.of();
		}

		List<Long> cardIds = drawnCards.keySet().stream().map(Card::getId).toList();
		Set<Long> ownedCardIds = new HashSet<>(collection.findOwnedCardIds(player.getId(), cardIds));
		List<Long> wandererIds = drawnCards.keySet().stream()
				.filter(card -> card.getRarity().getDurationDays() != null)
				.map(Card::getId)
				.toList();
		Map<Long, CollectionCard> ownedWanderers = new HashMap<>();
		if (!wandererIds.isEmpty()) {
			for (CollectionCard owned : collection.findOwned(player.getId(), wandererIds)) {
				ownedWanderers.put(owned.getId().getCardId(), owned);
			}
		}

		Map<Long, Added> addedCards = new LinkedHashMap<>();
		for (Map.Entry<Card, Integer> entry : drawnCards.entrySet()) {
			Card card = entry.getKey();
			int quantity = entry.getValue();
			Instant now = clock.instant();
			Integer days = card.getRarity().getDurationDays();

			if (days == null) {
				collection.addPermanent(player.getId(), card.getId(), quantity, now);
				addedCards.put(card.getId(), new Added(!ownedCardIds.contains(card.getId()), null, false));
				continue;
			}

			Duration stay = Duration.ofDays((long) days * quantity);
			CollectionCard owned = ownedWanderers.get(card.getId());
			if (owned != null && owned.getExpiresAt().isAfter(now)) {
				owned.setExpiresAt(owned.getExpiresAt().plus(stay));
				addedCards.put(card.getId(), new Added(false, owned.getExpiresAt(), false));
				continue;
			}
			if (owned != null) {
				archiveStay(owned);
				owned.setAcquiredAt(now);
				owned.setExpiresAt(now.plus(stay));
				addedCards.put(card.getId(), new Added(true, owned.getExpiresAt(), true));
				continue;
			}
			CollectionCard arrived = collection.save(newCard(player, card, 1, now, now.plus(stay)));
			addedCards.put(card.getId(), new Added(true, arrived.getExpiresAt(), false));
		}
		return addedCards;
	}

	/** {@code isNew} is true when the card was not on board before; {@code expiresAt} is null for permanent cards. */
	public record Added(boolean isNew, Instant expiresAt, boolean departed) {
	}

	private void archiveStay(CollectionCard ended) {
		MemoryArchive stay = new MemoryArchive();
		stay.setPlayer(ended.getPlayer());
		stay.setCard(ended.getCard());
		stay.setArrivedAt(ended.getAcquiredAt());
		stay.setDepartedAt(ended.getExpiresAt());
		archive.save(stay);
	}

	private static CollectionCard newCard(Player player, Card card, int quantity, Instant now, Instant expiresAt) {
		CollectionCard owned = new CollectionCard();
		owned.setPlayer(player);
		owned.setCard(card);
		owned.setQuantity(quantity);
		owned.setAcquiredAt(now);
		owned.setExpiresAt(expiresAt);
		return owned;
	}

	/**
	 * Locks the collection rows of the cards of a trade for both players and returns the copies owned, by player
	 * and card. Rows not found mean 0 copies.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Map<Long, Map<Long, Integer>> lockForTrade(long firstPlayerId, long secondPlayerId, Collection<Long> cardIds) {
		Map<Long, Map<Long, Integer>> owned = new java.util.HashMap<>();
		owned.put(firstPlayerId, new java.util.HashMap<>());
		owned.put(secondPlayerId, new java.util.HashMap<>());
		long first = Math.min(firstPlayerId, secondPlayerId);
		long second = Math.max(firstPlayerId, secondPlayerId);
		for (Object[] row : collection.lockRows(first, second, cardIds)) {
			owned.get(((Number) row[0]).longValue()).put(((Number) row[1]).longValue(), ((Number) row[2]).intValue());
		}
		return owned;
	}

	/** Permanent copies owned, the count of the minimum collection rule (TRADE-12). */
	@Transactional(propagation = Propagation.MANDATORY)
	public int countPermanent(long playerId) {
		return collection.countPermanent(playerId);
	}

	/**
	 * Moves permanent copies from one player to another with atomic statements. The caller holds the row locks
	 * and has checked the copies, so this never fails halfway.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void transfer(long fromPlayerId, long toPlayerId, long cardId, int quantity, int ownedBefore) {
		int removed = ownedBefore == quantity
				? collection.removeAll(fromPlayerId, cardId, quantity)
				: collection.removeSome(fromPlayerId, cardId, quantity);
		if (removed != 1) {
			throw new IllegalStateException("Card " + cardId + " changed while locked");
		}
		collection.addPermanent(toPlayerId, cardId, quantity, clock.instant());
	}

	/** The copies the player owns of the given cards, by card id; cards not owned are missing from the map. */
	@Transactional(readOnly = true)
	public Map<Long, CollectionCard> owned(long playerId, Collection<Long> cardIds) {
		if (cardIds.isEmpty()) {
			return Map.of();
		}
		return collection.findOwned(playerId, cardIds).stream()
				.collect(Collectors.toMap(c -> c.getId().getCardId(), Function.identity()));
	}
}
