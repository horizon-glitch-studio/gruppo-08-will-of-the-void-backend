package com.horizonglitch.wotv.pack;

import com.horizonglitch.wotv.card.Card;
import com.horizonglitch.wotv.card.CardRepository;
import com.horizonglitch.wotv.card.Rarity;
import com.horizonglitch.wotv.card.RarityRepository;
import com.horizonglitch.wotv.common.ApiError.FieldErrorItem;
import com.horizonglitch.wotv.common.ApiException;
import com.horizonglitch.wotv.common.PageResponse;
import com.horizonglitch.wotv.common.Paging;
import com.horizonglitch.wotv.config.AppProperties;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Event packs of the backoffice (api-contract-draft/07-backoffice.md, rules/packs.md PACK-01 to PACK-06). The team
 * chooses name, window and Wanderer cards; price and odds come from the rules.
 */
@Service
@Transactional(readOnly = true)
public class BackofficeEventPackService {

	/**
	 * Odds of the event pack (PACK-05, "Event pack" column), in percent, by slot. The standard pack keeps its own
	 * odds in V2__reference_data.sql.
	 */
	static final Map<Integer, Map<String, BigDecimal>> EVENT_ODDS = Map.of(
			1, odds("Captive", "70.00", "Conscript", "30.00"),
			2, odds("Captive", "70.00", "Conscript", "30.00"),
			3, odds("Captive", "70.00", "Conscript", "30.00"),
			4, odds("Conscript", "75.00", "Soldier", "25.00"),
			5, odds("Soldier", "84.00", "Champion", "11.00", "Elect", "1.50", "Wanderer", "3.50"));

	static final int NAME_MAX = 100;

	/** An end sent a little in the past, such as "now" from the browser, is read as now. */
	static final Duration END_SKEW = Duration.ofMinutes(1);

	private final PackTypeRepository packTypes;
	private final EventPackCardRepository eventCards;
	private final PackOpeningRepository openings;
	private final CardRepository cards;
	private final RarityRepository rarities;
	private final Clock clock;
	private final String wandererRarity;

	public BackofficeEventPackService(PackTypeRepository packTypes, EventPackCardRepository eventCards,
			PackOpeningRepository openings, CardRepository cards, RarityRepository rarities, Clock clock,
			AppProperties properties) {
		this.packTypes = packTypes;
		this.eventCards = eventCards;
		this.openings = openings;
		this.cards = cards;
		this.rarities = rarities;
		this.clock = clock;
		this.wandererRarity = properties.packs().wandererRarity();
	}

	/** Event packs, the newest window first, optionally of one status. */
	public PageResponse<BackofficeEventPackResponses.EventPackView> search(EventStatus status, Integer page,
			Integer size) {
		PageRequest pageable = Paging.of(page, size, Sort.unsorted());
		Instant now = clock.instant();
		List<PackType> all = packTypes.findByKindOrderByAvailableFromDescIdDesc(PackKind.EVENT).stream()
				.filter(p -> status == null || EventStatus.of(p, now) == status).toList();
		int from = (int) Math.min(pageable.getOffset(), all.size());
		int to = Math.min(from + pageable.getPageSize(), all.size());
		return PageResponse.of(new PageImpl<>(all.subList(from, to), pageable, all.size()), p -> view(p, now));
	}

	public BackofficeEventPackResponses.EventPackView get(int packTypeId) {
		return view(find(packTypeId), clock.instant());
	}

	@Transactional
	public BackofficeEventPackResponses.EventPackView create(BackofficeEventPackRequests.EventPackInput input) {
		Instant now = clock.instant();
		List<FieldErrorItem> errors = new ArrayList<>();
		String name = checkName(input.name(), errors);
		checkWindow(input.availableFrom(), input.availableUntil(), true, now, errors);
		List<Card> wanderers = checkCards(input.eventCardIds(), errors);
		if (!errors.isEmpty()) {
			throw ApiException.validation(errors);
		}
		checkOverlap(input.availableFrom(), input.availableUntil(), -1);

		PackType pack = new PackType();
		pack.setName(name);
		pack.setKind(PackKind.EVENT);
		pack.setShardCost(price());
		pack.setAvailableFrom(input.availableFrom());
		pack.setAvailableUntil(input.availableUntil());
		packTypes.saveAndFlush(pack);
		addSlots(pack);
		packTypes.saveAndFlush(pack);
		saveCards(pack, wanderers);
		return view(pack, now);
	}

	/**
	 * Edits an event pack. Before the start everything can change; while on sale only the end, and not into the
	 * past; after the end nothing. A field left out keeps its value.
	 */
	@Transactional
	public BackofficeEventPackResponses.EventPackView update(int packTypeId,
			BackofficeEventPackRequests.EventPackInput input) {
		PackType pack = find(packTypeId);
		Instant now = clock.instant();
		EventStatus status = EventStatus.of(pack, now);
		if (status == EventStatus.ENDED || status == EventStatus.CANCELLED) {
			throw eventEnded();
		}
		List<FieldErrorItem> errors = new ArrayList<>();
		if (status == EventStatus.ON_SALE) {
			boolean nameChanged = input.name() != null && !input.name().trim().equals(pack.getName());
			boolean startChanged = input.availableFrom() != null && !input.availableFrom().equals(pack.getAvailableFrom());
			boolean cardsChanged = input.eventCardIds() != null
					&& !new HashSet<>(input.eventCardIds()).equals(new HashSet<>(eventCards.findCardIds(pack.getId())));
			if (nameChanged || startChanged || cardsChanged) {
				throw new ApiException(HttpStatus.CONFLICT, "EVENT_ALREADY_STARTED",
						"Only the end of an event on sale can change.");
			}
			if (input.availableUntil() == null) {
				return view(pack, now);
			}
			Instant until = input.availableUntil();
			if (until.isBefore(now.minus(END_SKEW))) {
				throw ApiException.validation(List.of(new FieldErrorItem("availableUntil", "EVENT_END_IN_PAST")));
			}
			if (until.isBefore(now)) {
				until = now;
			}
			// Shortening never creates an overlap; extending must not reach the next event.
			if (until.isAfter(pack.getAvailableUntil())) {
				checkOverlap(pack.getAvailableUntil(), until, pack.getId());
			}
			pack.setAvailableUntil(until);
			return view(packTypes.saveAndFlush(pack), now);
		}

		// SCHEDULED: everything can change, with the checks of a create.
		String name = input.name() == null ? pack.getName() : checkName(input.name(), errors);
		Instant from = input.availableFrom() == null ? pack.getAvailableFrom() : input.availableFrom();
		Instant until = input.availableUntil() == null ? pack.getAvailableUntil() : input.availableUntil();
		checkWindow(from, until, input.availableFrom() != null, now, errors);
		List<Card> wanderers = input.eventCardIds() == null ? null : checkCards(input.eventCardIds(), errors);
		if (!errors.isEmpty()) {
			throw ApiException.validation(errors);
		}
		checkOverlap(from, until, pack.getId());
		pack.setName(name);
		pack.setAvailableFrom(from);
		pack.setAvailableUntil(until);
		packTypes.saveAndFlush(pack);
		if (wanderers != null) {
			eventCards.deleteByPackTypeId(pack.getId());
			pack = find(packTypeId);
			saveCards(pack, wanderers);
		}
		return view(pack, now);
	}

	/** Cancels an event that has not started; it stays in the list as CANCELLED. Cancelling it again does nothing. */
	@Transactional
	public void cancel(int packTypeId) {
		PackType pack = find(packTypeId);
		switch (EventStatus.of(pack, clock.instant())) {
			case SCHEDULED -> pack.setActive(false);
			case CANCELLED -> {
			}
			case ON_SALE -> throw new ApiException(HttpStatus.CONFLICT, "EVENT_ALREADY_STARTED",
					"An event that started cannot be cancelled: set its end to stop the sale.");
			case ENDED -> throw eventEnded();
		}
	}

	private String checkName(String raw, List<FieldErrorItem> errors) {
		String name = raw == null ? null : raw.trim();
		if (name == null || name.isEmpty()) {
			errors.add(new FieldErrorItem("name", "FIELD_REQUIRED"));
		} else if (name.length() > NAME_MAX) {
			errors.add(new FieldErrorItem("name", "EVENT_NAME_TOO_LONG"));
		}
		return name;
	}

	private static void checkWindow(Instant from, Instant until, boolean newStart, Instant now,
			List<FieldErrorItem> errors) {
		if (from == null) {
			errors.add(new FieldErrorItem("availableFrom", "FIELD_REQUIRED"));
		} else if (newStart && !from.isAfter(now)) {
			errors.add(new FieldErrorItem("availableFrom", "EVENT_START_IN_PAST"));
		}
		if (until == null) {
			errors.add(new FieldErrorItem("availableUntil", "FIELD_REQUIRED"));
		} else if (from != null && !until.isAfter(from)) {
			errors.add(new FieldErrorItem("availableUntil", "EVENT_WINDOW_INVALID"));
		}
	}

	/** At least one active Wanderer card, no repetitions (PACK-03, PACK-06). */
	private List<Card> checkCards(List<Long> ids, List<FieldErrorItem> errors) {
		if (ids == null || ids.isEmpty()) {
			errors.add(new FieldErrorItem("eventCardIds", "EVENT_CARDS_REQUIRED"));
			return List.of();
		}
		Map<Long, Card> found = new LinkedHashMap<>();
		cards.findAllById(ids.stream().filter(Objects::nonNull).toList()).forEach(c -> found.put(c.getId(), c));
		Set<Long> seen = new HashSet<>();
		List<Card> result = new ArrayList<>();
		for (int i = 0; i < ids.size(); i++) {
			String field = "eventCardIds[" + i + "]";
			Long id = ids.get(i);
			Card card = id == null ? null : found.get(id);
			if (card == null) {
				errors.add(new FieldErrorItem(field, "CARD_NOT_FOUND"));
			} else if (!seen.add(id)) {
				errors.add(new FieldErrorItem(field, "EVENT_CARD_DUPLICATED"));
			} else if (!card.getRarity().getName().equals(wandererRarity)) {
				errors.add(new FieldErrorItem(field, "EVENT_CARD_NOT_WANDERER"));
			} else if (!card.isActive()) {
				errors.add(new FieldErrorItem(field, "EVENT_CARD_INACTIVE"));
			} else {
				result.add(card);
			}
		}
		return result;
	}

	/** Only one event at a time (PACK-03): the window cannot overlap another event that is not cancelled. */
	private void checkOverlap(Instant from, Instant until, int excludedId) {
		List<PackType> overlapping = packTypes.findOverlappingEvents(from, until, excludedId);
		if (!overlapping.isEmpty()) {
			PackType other = overlapping.getFirst();
			throw new ApiException(HttpStatus.CONFLICT, "EVENT_OVERLAP", "Another event is on sale in this window.",
					Map.of("packTypeId", other.getId(), "name", other.getName(),
							"availableFrom", other.getAvailableFrom().toString(),
							"availableUntil", other.getAvailableUntil().toString()));
		}
	}

	/** The 5 slots with the event odds of PACK-05. */
	private void addSlots(PackType pack) {
		for (Map.Entry<Integer, Map<String, BigDecimal>> entry : new TreeMap<>(EVENT_ODDS).entrySet()) {
			PackSlot slot = new PackSlot();
			slot.setId(new PackSlotId(pack.getId(), entry.getKey().shortValue()));
			slot.setPackType(pack);
			for (Map.Entry<String, BigDecimal> odds : entry.getValue().entrySet()) {
				Rarity rarity = rarities.findByName(odds.getKey())
						.orElseThrow(() -> new IllegalStateException("Rarity " + odds.getKey() + " is missing"));
				slot.getRarities().add(new PackSlotRarity(slot, rarity, odds.getValue()));
			}
			pack.getSlots().add(slot);
		}
	}

	private void saveCards(PackType pack, List<Card> wanderers) {
		for (Card card : wanderers) {
			EventPackCard row = new EventPackCard();
			row.setId(new EventPackCardId(pack.getId(), card.getId()));
			row.setPackType(pack);
			row.setCard(card);
			eventCards.save(row);
		}
		eventCards.flush();
	}

	/** Every pack costs the same (PACK-04, PACK_PRICE): the price of the standard pack of V2__reference_data.sql. */
	private int price() {
		return packTypes.findFirstByKindAndActiveTrueOrderById(PackKind.STANDARD)
				.orElseThrow(() -> new IllegalStateException("The standard pack is missing")).getShardCost();
	}

	private BackofficeEventPackResponses.EventPackView view(PackType pack, Instant now) {
		List<PackResponses.SlotView> slots = pack.getSlots().stream()
				.sorted((a, b) -> Short.compare(a.getId().getPosition(), b.getId().getPosition()))
				.map(slot -> new PackResponses.SlotView(slot.getId().getPosition(),
						slot.getRarities().stream()
								.sorted((a, b) -> Integer.compare(a.getRarity().getSortOrder(), b.getRarity().getSortOrder()))
								.map(r -> new PackResponses.RarityOddsView(r.getRarity().getId(), r.getRarity().getName(),
										r.getProbability()))
								.toList()))
				.toList();
		List<BackofficeEventPackResponses.EventCard> wanderers = eventCards.findWithCards(pack.getId()).stream()
				.map(e -> new BackofficeEventPackResponses.EventCard(e.getCard().getId(), e.getCard().getName()))
				.toList();
		return new BackofficeEventPackResponses.EventPackView(pack.getId(), pack.getName(), pack.getShardCost(),
				pack.getAvailableFrom(), pack.getAvailableUntil(), EventStatus.of(pack, now), wanderers, slots,
				openings.countByPackType_Id(pack.getId()));
	}

	private PackType find(int packTypeId) {
		return packTypes.findByIdAndKind(packTypeId, PackKind.EVENT)
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "EVENT_PACK_NOT_FOUND",
						"The event pack does not exist."));
	}

	private static ApiException eventEnded() {
		return new ApiException(HttpStatus.CONFLICT, "EVENT_ENDED", "The event is over or cancelled: it cannot change.");
	}

	private static Map<String, BigDecimal> odds(String... pairs) {
		Map<String, BigDecimal> map = new LinkedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2) {
			map.put(pairs[i], new BigDecimal(pairs[i + 1]));
		}
		return map;
	}
}
