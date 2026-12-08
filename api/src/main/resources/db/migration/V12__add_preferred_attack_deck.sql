ALTER TABLE "player"
  ADD COLUMN "attack_deck_id" bigint UNIQUE;

ALTER TABLE "player"
  ADD FOREIGN KEY ("attack_deck_id") REFERENCES "deck" ("id") ON DELETE SET NULL
  DEFERRABLE INITIALLY IMMEDIATE;
