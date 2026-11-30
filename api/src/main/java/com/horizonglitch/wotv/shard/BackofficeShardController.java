package com.horizonglitch.wotv.shard;

import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/backoffice/players")
@Tag(name = "Backoffice")
public class BackofficeShardController {

	private final ShardService shards;

	public BackofficeShardController(ShardService shards) {
		this.shards = shards;
	}

	@PostMapping("/{username}/shards")
	@Operation(summary = "Credit Shards to a player", security = @SecurityRequirement(name = "bearer"))
	public ShardResponses.AdminGrant grantShards(@PathVariable String username,
			@Valid @RequestBody ShardRequests.AdminGrant request) {
		return shards.grantAdmin(username, request.amount());
	}
}
