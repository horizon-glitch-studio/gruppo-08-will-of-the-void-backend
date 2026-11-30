package com.horizonglitch.wotv.pack;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PackTypeRepository extends JpaRepository<PackType, Integer> {

	List<PackType> findByActiveTrueOrderById();

	Optional<PackType> findByIdAndActiveTrue(Integer id);

	/** Packs of a kind, the newest window first: the event packs of the backoffice. */
	List<PackType> findByKindOrderByAvailableFromDescIdDesc(PackKind kind);

	Optional<PackType> findByIdAndKind(Integer id, PackKind kind);

	/** The first active pack of a kind: the standard pack sets the price of every pack (PACK-04). */
	Optional<PackType> findFirstByKindAndActiveTrueOrderById(PackKind kind);

	/** Event packs not cancelled whose window overlaps [from, until), except {@code excludedId} (PACK-03). */
	@Query("""
			select p from PackType p where p.kind = com.horizonglitch.wotv.pack.PackKind.EVENT and p.active = true
			and p.id <> :excludedId and p.availableFrom < :until and p.availableUntil > :from order by p.availableFrom
			""")
	List<PackType> findOverlappingEvents(@Param("from") Instant from, @Param("until") Instant until,
			@Param("excludedId") Integer excludedId);
}
