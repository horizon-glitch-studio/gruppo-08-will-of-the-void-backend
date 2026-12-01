-- Will of the Void – starter deck: populate the catalog table and give it to
-- every existing Summoner (one-time migration, idempotent).
-- Starter deck = same 30 cards for everyone, all factions, no Wanderer.
-- Rows refer to cards, factions and rarities by name, never by generated id.

-- 1) Populate starter_deck_card (catalog of the starter deck, same for everyone)
INSERT INTO "starter_deck_card" ("card_id", "quantity")
SELECT c.id, s.quantity
FROM (VALUES
  -- Lava
  ('Scorpyro', 'Lava', 'Captive', 2),
  ('Embervix', 'Lava', 'Conscript', 2),
  ('Plumewyrm', 'Lava', 'Soldier', 1),
  -- Radio
  ('Uranura', 'Radio', 'Captive', 2),
  ('Beatler', 'Radio', 'Conscript', 2),
  ('Cnidion', 'Radio', 'Soldier', 1),
  -- Electro
  ('Sparkit', 'Electro', 'Captive', 2),
  ('Teslon', 'Electro', 'Conscript', 2),
  ('Movolth', 'Electro', 'Soldier', 1),
  -- Matte
  ('Lumivora', 'Matte', 'Captive', 2),
  ('Hurcrick', 'Matte', 'Conscript', 2),
  ('Murkpard', 'Matte', 'Soldier', 1),
  -- Ice
  ('Sleetseal', 'Ice', 'Captive', 2),
  ('Carapax', 'Ice', 'Conscript', 2),
  ('Wolfrost', 'Ice', 'Soldier', 1),
  -- Metal
  ('Antomator', 'Metal', 'Captive', 2),
  ('Vaultbug', 'Metal', 'Conscript', 2),
  ('Hydrargus', 'Metal', 'Soldier', 1)
) AS s (card_name, faction_name, rarity_name, quantity)
JOIN "card" c ON c.name = s.card_name
JOIN "faction" f ON f.name = s.faction_name AND c.faction_id = f.id
JOIN "rarity" r ON r.name = s.rarity_name AND c.rarity_id = r.id
ON CONFLICT ("card_id") DO NOTHING;

-- 2) Give starter cards to every existing player (if they don't already own them)
INSERT INTO "collection_card" ("player_id", "card_id", "quantity", "acquired_at", "expires_at")
SELECT p.id, sdc.card_id, sdc.quantity, now(), NULL
FROM "player" p
CROSS JOIN "starter_deck_card" sdc
ON CONFLICT ("player_id", "card_id") DO NOTHING;

-- 3) Create the "Starter deck" for every player who doesn't have one yet
WITH new_decks AS (
  INSERT INTO "deck" ("player_id", "name", "status", "created_at", "updated_at")
  SELECT p.id, 'Starter deck', 'VALID', now(), now()
  FROM "player" p
  WHERE NOT EXISTS (
    SELECT 1 FROM "deck" d WHERE d.player_id = p.id AND d.name = 'Starter deck'
  )
  RETURNING "id", "player_id"
),
starter_cards AS (
  SELECT "card_id", "quantity" FROM "starter_deck_card"
)
INSERT INTO "deck_card" ("deck_id", "card_id", "quantity")
SELECT nd."id", sc."card_id", sc."quantity"
FROM new_decks nd
CROSS JOIN starter_cards sc
ON CONFLICT ("deck_id", "card_id") DO NOTHING;