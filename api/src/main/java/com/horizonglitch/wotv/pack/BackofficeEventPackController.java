package com.horizonglitch.wotv.pack;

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

/** Event pack routes of api-contract-draft/07-backoffice.md. Every route needs the ADMIN role (see SecurityConfig). */
@RestController
@RequestMapping("/api/v1/backoffice/event-packs")
@Tag(name = "Backoffice")
public class BackofficeEventPackController {

	private final BackofficeEventPackService service;

	public BackofficeEventPackController(BackofficeEventPackService service) {
		this.service = service;
	}

	@Operation(summary = "Event packs, the newest first; status is SCHEDULED, ON_SALE, ENDED or CANCELLED",
			security = @SecurityRequirement(name = "bearer"))
	@GetMapping
	public PageResponse<BackofficeEventPackResponses.EventPackView> eventPacks(
			@RequestParam(required = false) EventStatus status,
			@RequestParam(required = false) Integer page,
			@RequestParam(required = false) Integer size) {
		return service.search(status, page, size);
	}

	@Operation(summary = "An event pack", security = @SecurityRequirement(name = "bearer"))
	@GetMapping("/{packTypeId}")
	public BackofficeEventPackResponses.EventPackView eventPack(@PathVariable int packTypeId) {
		return service.get(packTypeId);
	}

	@Operation(summary = "Create an event pack (PACK-03, PACK-05)", security = @SecurityRequirement(name = "bearer"))
	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public BackofficeEventPackResponses.EventPackView create(
			@RequestBody BackofficeEventPackRequests.EventPackInput input) {
		return service.create(input);
	}

	@Operation(summary = "Edit an event pack: everything before the start, only the end while on sale",
			security = @SecurityRequirement(name = "bearer"))
	@PutMapping("/{packTypeId}")
	public BackofficeEventPackResponses.EventPackView update(@PathVariable int packTypeId,
			@RequestBody BackofficeEventPackRequests.EventPackInput input) {
		return service.update(packTypeId, input);
	}

	@Operation(summary = "Cancel an event pack that has not started", security = @SecurityRequirement(name = "bearer"))
	@DeleteMapping("/{packTypeId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void cancel(@PathVariable int packTypeId) {
		service.cancel(packTypeId);
	}
}
