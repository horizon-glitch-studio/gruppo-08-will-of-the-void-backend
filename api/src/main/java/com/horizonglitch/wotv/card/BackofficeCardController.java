package com.horizonglitch.wotv.card;

import com.horizonglitch.wotv.common.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Card routes of api-contract-draft/07-backoffice.md. Every route needs the ADMIN role (see SecurityConfig). */
@RestController
@RequestMapping("/api/v1/backoffice")
@Tag(name = "Backoffice")
public class BackofficeCardController {

	private final BackofficeCardService service;

	public BackofficeCardController(BackofficeCardService service) {
		this.service = service;
	}

	@Operation(summary = "Cards, active and inactive; sort is id, name, attack, defense, rarity or atkShare",
			security = @SecurityRequirement(name = "bearer"))
	@GetMapping("/cards")
	public PageResponse<BackofficeCardResponses.CardView> cards(
			@RequestParam(required = false) Integer factionId,
			@RequestParam(required = false) Integer rarityId,
			@RequestParam(required = false) String search,
			@RequestParam(required = false) Boolean active,
			@RequestParam(required = false) String sort,
			@RequestParam(required = false) Integer page,
			@RequestParam(required = false) Integer size) {
		return service.search(factionId, rarityId, search, active, sort, page, size);
	}

	@Operation(summary = "A card, active or not", security = @SecurityRequirement(name = "bearer"))
	@GetMapping("/cards/{cardId}")
	public BackofficeCardResponses.CardView card(@PathVariable long cardId) {
		return service.card(cardId);
	}

	@Operation(summary = "Create a card (CARD-02, CARD-03, CARD-06, CARD-07)", security = @SecurityRequirement(name = "bearer"))
	@PostMapping("/cards")
	@ResponseStatus(HttpStatus.CREATED)
	public BackofficeCardResponses.CardView create(@RequestBody BackofficeCardRequests.CardInput input) {
		return service.create(input);
	}

	@Operation(summary = "Replace the editable fields of a card; faction and rarity are fixed",
			security = @SecurityRequirement(name = "bearer"))
	@PutMapping("/cards/{cardId}")
	public BackofficeCardResponses.CardView update(@PathVariable long cardId,
			@RequestBody BackofficeCardRequests.CardInput input) {
		return service.update(cardId, input);
	}

	@Operation(summary = "Check a card without saving it", security = @SecurityRequirement(name = "bearer"))
	@PostMapping("/cards/validate")
	public BackofficeCardResponses.ValidationView validate(@RequestBody BackofficeCardRequests.ValidateInput input) {
		return service.validate(input);
	}

	@Operation(summary = "Activate a card", security = @SecurityRequirement(name = "bearer"))
	@PutMapping("/cards/{cardId}/active")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void activate(@PathVariable long cardId) {
		service.activate(cardId);
	}

	@Operation(summary = "Deactivate a card", security = @SecurityRequirement(name = "bearer"))
	@DeleteMapping("/cards/{cardId}/active")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void deactivate(@PathVariable long cardId) {
		service.deactivate(cardId);
	}

	@Operation(summary = "ATK shares of a faction against CARD-06 and CARD-07", security = @SecurityRequirement(name = "bearer"))
	@GetMapping("/factions/{factionId}/balance")
	public BackofficeCardResponses.BalanceView balance(@PathVariable int factionId) {
		return service.balance(factionId);
	}
}
