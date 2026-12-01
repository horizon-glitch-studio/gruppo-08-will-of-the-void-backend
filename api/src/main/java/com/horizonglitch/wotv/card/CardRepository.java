package com.horizonglitch.wotv.card;

import java.util.Collection;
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
}
