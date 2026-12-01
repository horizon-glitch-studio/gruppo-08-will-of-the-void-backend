package com.horizonglitch.wotv.card;

import com.horizonglitch.wotv.common.ApiError.FieldErrorItem;
import com.horizonglitch.wotv.common.ApiException;
import com.horizonglitch.wotv.common.PageResponse;
import com.horizonglitch.wotv.common.Paging;
import com.horizonglitch.wotv.config.AppProperties;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The card catalog of the backoffice (api-contract-draft/07-backoffice.md): create, edit, activate and deactivate
 * cards, with the checks of CARD-08 (CARD-02, CARD-03, CARD-06 and CARD-07).
 */
@Service
@Transactional(readOnly = true)
public class BackofficeCardService {

	/** Allowed values of {@code sort}; the default is the card id. The catalog is small, so it is sorted in memory. */
	private static final Map<String, Comparator<Card>> SORTS = Map.of(
			"id", Comparator.comparing(Card::getId),
			"name", Comparator.comparing((Card c) -> c.getName().toLowerCase()).thenComparing(Card::getId),
			"attack", Comparator.comparing((Card c) -> -c.getAttack()).thenComparing(Card::getId),
			"defense", Comparator.comparing((Card c) -> -c.getDefense()).thenComparing(Card::getId),
			"rarity", Comparator.comparing((Card c) -> c.getRarity().getSortOrder()).thenComparing(Card::getId),
			"atkShare", Comparator.comparing((Card c) -> -share(c)).thenComparing(Card::getId));

	static final int NAME_MAX = 100;
	static final int DESCRIPTION_MAX = 300;
	static final int IMAGE_ALT_MAX = 255;

	private final CardRepository cards;
	private final FactionRepository factions;
	private final RarityRepository rarities;
	private final StarterDeckCardRepository starterDeck;
	private final CardImages images;
	private final Clock clock;
	private final AppProperties.Cards rules;
	private final AppProperties.Packs packs;

	public BackofficeCardService(CardRepository cards, FactionRepository factions, RarityRepository rarities,
			StarterDeckCardRepository starterDeck, CardImages images, Clock clock, AppProperties properties) {
		this.cards = cards;
		this.factions = factions;
		this.rarities = rarities;
		this.starterDeck = starterDeck;
		this.images = images;
		this.clock = clock;
		this.rules = properties.cards();
		this.packs = properties.packs();
	}

	/** Active and inactive cards, filtered by faction, rarity, part of the name and state. */
	public PageResponse<BackofficeCardResponses.CardView> search(Integer factionId, Integer rarityId, String search,
			Boolean active, String sort, Integer page, Integer size) {
		Comparator<Card> order = SORTS.get(sort == null ? "id" : sort);
		if (order == null) {
			throw ApiException.validation(List.of(new FieldErrorItem("sort", "SORT_INVALID")));
		}
		PageRequest pageable = Paging.of(page, size, Sort.unsorted());
		Specification<Card> spec = (root, query, cb) -> cb.conjunction();
		if (factionId != null) {
			spec = spec.and((root, query, cb) -> cb.equal(root.get("faction").get("id"), factionId));
		}
		if (rarityId != null) {
			spec = spec.and((root, query, cb) -> cb.equal(root.get("rarity").get("id"), rarityId));
		}
		if (active != null) {
			spec = spec.and((root, query, cb) -> cb.equal(root.get("active"), active));
		}
		if (search != null && !search.isBlank()) {
			String pattern = "%" + search.trim().toLowerCase().replace("%", "\\%").replace("_", "\\_") + "%";
			spec = spec.and((root, query, cb) -> cb.like(cb.lower(root.get("name")), pattern, '\\'));
		}
		List<Card> all = new ArrayList<>(cards.findAll(spec));
		all.sort(order);
		int from = (int) Math.min(pageable.getOffset(), all.size());
		int to = Math.min(from + pageable.getPageSize(), all.size());
		return PageResponse.of(new PageImpl<>(all.subList(from, to), pageable, all.size()),
				BackofficeCardResponses.CardView::of);
	}

	public BackofficeCardResponses.CardView card(long cardId) {
		return BackofficeCardResponses.CardView.of(find(cardId));
	}

	public BackofficeCardResponses.BalanceView balance(int factionId) {
		Faction faction = factions.findById(factionId).orElseThrow(BackofficeCardService::factionNotFound);
		return BackofficeCardResponses.BalanceView.of(faction, balanceOf(entries(cards.findActiveByFaction(factionId))));
	}

	/** Checks a new card or an edit without saving it: every problem is reported, the answer is always 200. */
	public BackofficeCardResponses.ValidationView validate(BackofficeCardRequests.ValidateInput input) {
		Card existing = input.cardId() == null ? null : find(input.cardId());
		Check check = check(input.card(), existing);
		List<FieldErrorItem> errors = new ArrayList<>(check.fieldErrors());
		errors.addAll(check.conflicts());
		if (check.unbalanced()) {
			errors.add(new FieldErrorItem("attack", "CARD_UNBALANCED"));
		}
		BackofficeCardResponses.BalanceView balance = check.faction() == null || check.rarity() == null
				? null : BackofficeCardResponses.BalanceView.of(check.faction(), check.after());
		return new BackofficeCardResponses.ValidationView(errors.isEmpty(), errors, balance);
	}

	@Transactional
	public BackofficeCardResponses.CardView create(BackofficeCardRequests.CardInput input) {
		Check check = check(input, null);
		Card card = new Card();
		card.setFaction(check.faction());
		card.setRarity(check.rarity());
		apply(check, input, card);
		return BackofficeCardResponses.CardView.of(cards.saveAndFlush(card));
	}

	@Transactional
	public BackofficeCardResponses.CardView update(long cardId, BackofficeCardRequests.CardInput input) {
		Card card = find(cardId);
		Check check = check(input, card);
		apply(check, input, card);
		return BackofficeCardResponses.CardView.of(cards.saveAndFlush(card));
	}

	/** Activates a card; the balance of its faction is checked as for an edit. Activating an active card does nothing. */
	@Transactional
	public void activate(long cardId) {
		Card card = find(cardId);
		if (card.isActive()) {
			return;
		}
		List<Card> current = cards.findActiveByFaction(card.getFaction().getId());
		List<FactionBalance.Entry> after = new ArrayList<>(entries(current));
		after.add(entry(card.getId(), card.getName(), card.getAttack(), card.getRarity()));
		FactionBalance.Result resultAfter = balanceOf(after);
		if (FactionBalance.isWorse(balanceOf(entries(current)), resultAfter)) {
			throw unbalanced(card.getFaction(), resultAfter);
		}
		card.setActive(true);
	}

	/**
	 * Deactivates a card: it leaves the public catalog and the packs, and owned copies stay playable (CARD-10).
	 * Refused when packs or the starter deck still need it.
	 */
	@Transactional
	public void deactivate(long cardId) {
		Card card = find(cardId);
		if (!card.isActive()) {
			return;
		}
		List<String> reasons = new ArrayList<>();
		if (starterDeck.existsById(card.getId())) {
			reasons.add("STARTER_DECK");
		}
		boolean wanderer = card.getRarity().getName().equals(packs.wandererRarity());
		if (!wanderer && cards.findRarityIdsOfPacksOnSaleOrScheduled(clock.instant()).contains(card.getRarity().getId())
				&& cards.countByRarityIdAndActiveTrue(card.getRarity().getId()) <= 1) {
			reasons.add("LAST_CARD_OF_RARITY");
		}
		if (cards.isInEventPackOnSaleOrScheduled(card.getId(), clock.instant())) {
			reasons.add("EVENT_PACK");
		}
		if (!reasons.isEmpty()) {
			throw new ApiException(HttpStatus.CONFLICT, "CARD_IN_USE", "The card is still needed by packs or the starter deck.",
					Map.of("reasons", reasons));
		}
		card.setActive(false);
	}

	/** Everything checked on a create or an edit, collected so that {@code validate} can report it all. */
	private record Check(Faction faction, Rarity rarity, List<FieldErrorItem> fieldErrors,
			List<FieldErrorItem> conflicts, String conflictCode, FactionBalance.Result after, boolean unbalanced) {
	}

	private Check check(BackofficeCardRequests.CardInput input, Card existing) {
		List<FieldErrorItem> errors = new ArrayList<>();
		List<FieldErrorItem> conflicts = new ArrayList<>();
		String conflictCode = null;

		String name = trim(input.name());
		if (name == null) {
			errors.add(new FieldErrorItem("name", "FIELD_REQUIRED"));
		} else if (name.length() > NAME_MAX) {
			errors.add(new FieldErrorItem("name", "CARD_NAME_TOO_LONG"));
		}
		String description = trim(input.description());
		if (description != null && description.length() > DESCRIPTION_MAX) {
			errors.add(new FieldErrorItem("description", "CARD_DESCRIPTION_TOO_LONG"));
		}
		String imageAlt = trim(input.imageAlt());
		if (imageAlt == null) {
			errors.add(new FieldErrorItem("imageAlt", "FIELD_REQUIRED"));
		} else if (imageAlt.length() > IMAGE_ALT_MAX) {
			errors.add(new FieldErrorItem("imageAlt", "CARD_IMAGE_ALT_TOO_LONG"));
		}

		// Faction and rarity: required on a create, fixed after it (CARD_FIELD_LOCKED).
		Faction faction = null;
		Rarity rarity = null;
		if (existing != null) {
			faction = existing.getFaction();
			rarity = existing.getRarity();
			if (input.factionId() != null && !input.factionId().equals(faction.getId())) {
				conflicts.add(new FieldErrorItem("factionId", "CARD_FIELD_LOCKED"));
				conflictCode = "CARD_FIELD_LOCKED";
			}
			if (input.rarityId() != null && !input.rarityId().equals(rarity.getId())) {
				conflicts.add(new FieldErrorItem("rarityId", "CARD_FIELD_LOCKED"));
				conflictCode = "CARD_FIELD_LOCKED";
			}
		} else {
			if (input.factionId() == null) {
				errors.add(new FieldErrorItem("factionId", "FIELD_REQUIRED"));
			} else {
				faction = factions.findById(input.factionId()).orElse(null);
				if (faction == null) {
					errors.add(new FieldErrorItem("factionId", "FACTION_NOT_FOUND"));
				}
			}
			if (input.rarityId() == null) {
				errors.add(new FieldErrorItem("rarityId", "FIELD_REQUIRED"));
			} else {
				rarity = rarities.findById(input.rarityId()).orElse(null);
				if (rarity == null) {
					errors.add(new FieldErrorItem("rarityId", "RARITY_NOT_FOUND"));
				}
			}
			if (faction != null && rarity != null && !matches(faction, rarity)) {
				errors.add(new FieldErrorItem("rarityId", "CARD_FACTION_RARITY_MISMATCH"));
			}
		}

		// ATK and DEF: at least 1 (CARD-02), and their sum is the points of the rarity (CARD-03).
		if (input.attack() == null) {
			errors.add(new FieldErrorItem("attack", "FIELD_REQUIRED"));
		} else if (input.attack() < 1) {
			errors.add(new FieldErrorItem("attack", "CARD_ATTACK_TOO_LOW"));
		}
		if (input.defense() == null) {
			errors.add(new FieldErrorItem("defense", "FIELD_REQUIRED"));
		} else if (input.defense() < 1) {
			errors.add(new FieldErrorItem("defense", "CARD_DEFENSE_TOO_LOW"));
		}
		boolean statsValid = input.attack() != null && input.defense() != null && input.attack() >= 1
				&& input.defense() >= 1;
		if (statsValid && rarity != null && input.attack() + input.defense() != rarity.getTotalPoints()) {
			errors.add(new FieldErrorItem("defense", "CARD_POINTS_MISMATCH"));
			statsValid = false;
		}

		// Image: the three widths must exist, in the folder of the faction.
		String imageUrl = trim(input.imageUrl());
		if (imageUrl == null) {
			errors.add(new FieldErrorItem("imageUrl", "FIELD_REQUIRED"));
		} else if (!images.exist(imageUrl)) {
			errors.add(new FieldErrorItem("imageUrl", "CARD_IMAGE_NOT_FOUND"));
		} else if (faction != null && !CardImages.folderIn(imageUrl).orElse("").equals(CardImages.folderOf(faction))) {
			errors.add(new FieldErrorItem("imageUrl", "CARD_IMAGE_FACTION_MISMATCH"));
		}

		if (name != null && cards.existsByNameIgnoreCaseAndIdNot(name, existing == null ? -1L : existing.getId())) {
			conflicts.add(new FieldErrorItem("name", "CARD_NAME_TAKEN"));
			if (conflictCode == null) {
				conflictCode = "CARD_NAME_TAKEN";
			}
		}

		// Balance of the faction (CARD-06, CARD-07), on its active cards with this card at its new values.
		FactionBalance.Result after = null;
		boolean unbalanced = false;
		if (faction != null && rarity != null) {
			List<Card> current = cards.findActiveByFaction(faction.getId());
			List<FactionBalance.Entry> afterEntries = new ArrayList<>();
			for (Card c : current) {
				if (existing == null || !c.getId().equals(existing.getId())) {
					afterEntries.add(entry(c.getId(), c.getName(), c.getAttack(), c.getRarity()));
				}
			}
			boolean counts = existing == null || existing.isActive();
			if (counts) {
				int attack = statsValid ? input.attack() : (existing != null ? existing.getAttack() : -1);
				if (attack > 0) {
					afterEntries.add(entry(existing == null ? null : existing.getId(),
							name != null ? name : existing != null ? existing.getName() : "", attack, rarity));
				}
			}
			after = balanceOf(afterEntries);
			unbalanced = statsValid && counts && FactionBalance.isWorse(balanceOf(entries(current)), after);
		}
		return new Check(faction, rarity, errors, conflicts, conflictCode, after, unbalanced);
	}

	/** Throws the first problem found, in the order of the contract: 400, then 409. Then copies the fields. */
	private void apply(Check check, BackofficeCardRequests.CardInput input, Card card) {
		if (!check.fieldErrors().isEmpty()) {
			throw ApiException.validation(check.fieldErrors());
		}
		if ("CARD_FIELD_LOCKED".equals(check.conflictCode())) {
			throw new ApiException(HttpStatus.CONFLICT, "CARD_FIELD_LOCKED",
					"Faction and rarity of a card cannot change after it is created.", check.conflicts());
		}
		if ("CARD_NAME_TAKEN".equals(check.conflictCode())) {
			throw new ApiException(HttpStatus.CONFLICT, "CARD_NAME_TAKEN", "Another card has the same name.",
					check.conflicts());
		}
		if (check.unbalanced()) {
			throw unbalanced(check.faction(), check.after());
		}
		card.setName(trim(input.name()));
		card.setDescription(trim(input.description()));
		card.setImageUrl(trim(input.imageUrl()));
		card.setImageAlt(trim(input.imageAlt()));
		card.setAttack(input.attack().shortValue());
		card.setDefense(input.defense().shortValue());
	}

	/** Gem cards are Elect, Noble Gas cards are Wanderer; the other rarities belong to the elemental factions. */
	private boolean matches(Faction faction, Rarity rarity) {
		Map<String, String> inert = new LinkedHashMap<>();
		inert.put(packs.electRarity(), "Gem");
		inert.put(packs.wandererRarity(), "Noble Gas");
		String required = inert.get(rarity.getName());
		return required != null ? faction.getName().equals(required) : !faction.isInert();
	}

	private FactionBalance.Result balanceOf(List<FactionBalance.Entry> entries) {
		return FactionBalance.of(entries, rules.atkShareMeanTolerance(), rules.balanceMinCards());
	}

	private static List<FactionBalance.Entry> entries(List<Card> list) {
		return list.stream().map(c -> entry(c.getId(), c.getName(), c.getAttack(), c.getRarity())).toList();
	}

	private static FactionBalance.Entry entry(Long id, String name, int attack, Rarity rarity) {
		return new FactionBalance.Entry(id, name, attack, rarity.getTotalPoints());
	}

	private static double share(Card card) {
		return card.getAttack() * 100.0 / card.getRarity().getTotalPoints();
	}

	private static String trim(String value) {
		return Optional.ofNullable(value).map(String::trim).filter(s -> !s.isEmpty()).orElse(null);
	}

	private Card find(long cardId) {
		return cards.findById(cardId).orElseThrow(CatalogService::cardNotFound);
	}

	private static ApiException unbalanced(Faction faction, FactionBalance.Result after) {
		return new ApiException(HttpStatus.CONFLICT, "CARD_UNBALANCED",
				"The change makes the balance of the faction worse (CARD-06, CARD-07).",
				Map.of("balanceAfter", BackofficeCardResponses.BalanceView.of(faction, after)));
	}

	static ApiException factionNotFound() {
		return new ApiException(HttpStatus.NOT_FOUND, "FACTION_NOT_FOUND", "The faction does not exist.");
	}
}
