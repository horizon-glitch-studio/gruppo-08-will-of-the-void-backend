package com.horizonglitch.wotv.player;

public final class AvatarResponses {

	private AvatarResponses() {
	}

	public record AvatarView(Short id, String key, String imageUrl) {

		public static AvatarView of(Avatar avatar) {
			return new AvatarView(avatar.getId(), avatar.getName(), avatar.getImageUrl());
		}
	}
}
