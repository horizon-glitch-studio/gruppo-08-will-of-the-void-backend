package com.horizonglitch.wotv.card;

import java.util.Collection;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CardRepository extends JpaRepository<Card, Long>, JpaSpecificationExecutor<Card> {

	Optional<Card> findByIdAndActiveTrue(Long id);

	@Query("select c from Card c join fetch c.faction join fetch c.rarity where c.id in :ids")
	List<Card> findAllWithFactionAndRarityByIdIn(@Param("ids") Collection<Long> ids);

	@Query("select c.rarity.id as rarityId, c.id as cardId from Card c "
			+ "where c.active = true and c.rarity.id in :rarityIds order by c.rarity.id, c.id")
	List<RarityCardId> findActiveIdsByRarityIds(@Param("rarityIds") Collection<Integer> rarityIds);

	interface RarityCardId {
		Integer getRarityId();

		Long getCardId();
	}
	@Query("select c.id from Card c where c.active = true and c.rarity.id = :rarityId order by c.id")
	List<Long> findActiveIdsByRarity(@Param("rarityId") Integer rarityId);

	/** Active cards of a faction, with their rarity: the cards the balance of CARD-06 and CARD-07 is about. */
	@Query("select c from Card c join fetch c.rarity where c.active = true and c.faction.id = :factionId order by c.id")
	List<Card> findActiveByFaction(@Param("factionId") Integer factionId);

	long countByRarityIdAndActiveTrue(Integer rarityId);

	/** Another card with the same name, ignoring case; {@code excludedId} is the card being edited, or -1. */
	boolean existsByNameIgnoreCaseAndIdNot(String name, Long excludedId);

	/** Rarities that a pack on sale or scheduled can draw: a standard pack, or an event that has not ended. */
	@Query(value = """
			select distinct psr.rarity_id from pack_slot_rarity psr
			join pack_type p on p.id = psr.pack_type_id
			where p.is_active and (p.kind = 'STANDARD' or p.available_until > :now)
			""", nativeQuery = true)
	List<Integer> findRarityIdsOfPacksOnSaleOrScheduled(@Param("now") Instant now);

	/** True when the card is a Wanderer of an event pack on sale or scheduled. */
	@Query(value = """
			select count(*) > 0 from event_pack_card e
			join pack_type p on p.id = e.pack_type_id
			where e.card_id = :cardId and p.is_active and p.available_until > :now
			""", nativeQuery = true)
	boolean isInEventPackOnSaleOrScheduled(@Param("cardId") Long cardId, @Param("now") Instant now);
}
