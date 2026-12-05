package com.horizonglitch.wotv.player;

public final class AvatarResponses {

	private AvatarResponses() {
	}

	public record AvatarView(String key, String imageUrl) {

		public static AvatarView of(Avatar avatar) {
			return new AvatarView(avatar.getName(), avatar.getImageUrl());
		}
	}
}
