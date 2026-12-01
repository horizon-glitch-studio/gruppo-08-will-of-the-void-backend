ALTER TABLE "deck" ADD COLUMN "cover_card_id" bigint;

ALTER TABLE "deck"
  ADD CONSTRAINT "fk_deck_cover_card"
  FOREIGN KEY ("cover_card_id") REFERENCES "card" ("id") ON DELETE SET NULL;
