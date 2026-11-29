package com.horizonglitch.wotv.player;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/avatars")
@Tag(name = "Avatars")
public class AvatarController {

	private final AvatarRepository avatars;

	public AvatarController(AvatarRepository avatars) {
		this.avatars = avatars;
	}

	@GetMapping
	@Operation(summary = "Available profile avatars and their image URLs")
	public List<AvatarResponses.AvatarView> list() {
		return avatars.findByActiveTrueOrderBySortOrderAsc().stream()
				.map(AvatarResponses.AvatarView::of)
				.toList();
	}
}
