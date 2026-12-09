# API Contract: Backoffice

Prefix: `/api/v1/backoffice`. Based on `card`, `faction`, `rarity`, `pack_type`, `pack_slot`, `pack_slot_rarity` and `event_pack_card`. Rules: CARD-01 … CARD-08 ([cards-and-rarities.md](https://github.com/horizon-glitch-studio/gruppo-08-will-of-the-void-docs/blob/main/rules/cards-and-rarities.md)) and PACK-01 … PACK-06 ([packs.md](https://github.com/horizon-glitch-studio/gruppo-08-will-of-the-void-docs/blob/main/rules/packs.md)).

The backoffice manages the card catalog (brief: "Backoffice for the card catalog") and the event packs, and lets the team credit Shards to a Summoner. It is used by the team, not by players.

## Access

- Every route needs `Authorization: Bearer <accessToken>` of a Summoner with role `ADMIN`. Without a valid token: 401 `TOKEN_INVALID`; with the role `USER`: 403 `FORBIDDEN`.
- There is no route to become `ADMIN`. The role is given at every start of the API to the accounts listed in `APP_ADMIN_USERNAMES` (comma-separated usernames of accounts already registered, see the README). The account sees the role from its next login or token refresh. Removing a name from the list does not take the role away.
- Errors use the common format of [01-auth-profile.md](01-auth-profile.md#0-conventions). Lists use the common pagination.

## What the backoffice does not manage

- **Factions, rarities and advantages.** They are rules (`factions.md`, `cards-and-rarities.md`, `decks.md`) and change only with a Flyway migration.
- **The standard pack.** Its odds and price are rules (PACK-02, PACK-04, PACK-05).
- **Images.** Card images are static files of the backend, in three widths (see [02-cards-collection-decks.md](02-cards-collection-decks.md#card-model)). The backoffice does not upload them: they are added to `static/cards/` with a pull request, and a card refers to them by `imageUrl`.
- **Starter deck and avatars.** They are reference data, added with a migration (DECK-11, DECK-12).
- **Players.** Collections, decks and matches are never edited by hand. Shards only grow, through the grant below, and every grant is a transaction in the Summoner's history.

## Cards

| Method | Route | Result |
|---|---|---|
| GET | `/backoffice/cards` | paginated list, active and inactive; filters `factionId`, `rarityId`, `search`, `active`, `sort` |
| GET | `/backoffice/cards/{cardId}` | one card, active or not |
| POST | `/backoffice/cards` | creates a card, 201 |
| PUT | `/backoffice/cards/{cardId}` | replaces the editable fields of a card |
| POST | `/backoffice/cards/validate` | checks a card without saving it, 200 |
| PUT | `/backoffice/cards/{cardId}/active` | activates a card, 204 |
| DELETE | `/backoffice/cards/{cardId}/active` | deactivates a card, 204 |
| GET | `/backoffice/factions/{factionId}/balance` | ATK shares of a faction against CARD-06 and CARD-07 |

### Backoffice card

The player card of [02-cards-collection-decks.md](02-cards-collection-decks.md#card-model), plus the fields only the team sees:

```json
{
  "id": 8,
  "name": "Basaltaur",
  "description": "Slow to start, it cracks the ground beneath its hooves once it charges. Once it runs, nothing can stop it.",
  "imageUrl": "/cards/lava/basaltaur",
  "imageAlt": "A huge bull of black basalt plates veined with glowing lava, with curved golden horns, charging head down as rocks burst from under its hooves.",
  "faction": { "id": 1, "name": "Lava", "inert": false },
  "rarity": { "id": 3, "name": "Soldier", "sortOrder": 3, "maxCopiesPerDeck": 2, "maxPerDeck": 8, "durationDays": null, "tradeable": true },
  "attack": 9,
  "defense": 11,
  "points": 20,
  "atkShare": 45.0,
  "active": true,
  "updatedAt": "2026-11-28T15:00:00Z"
}
```

- `points` is the ATK + DEF of the rarity (CARD-03). `atkShare` is the ATK share in percent, with one decimal (CARD-05). Players never see them (CARD-04).
- `sort` is `id` (default), `name`, `attack`, `defense`, `rarity` or `atkShare`.

### Create and edit

```json
{
  "name": "Basaltaur",
  "description": "Slow to start, it cracks the ground beneath its hooves once it charges.",
  "imageUrl": "/cards/lava/basaltaur",
  "imageAlt": "A huge bull of black basalt plates veined with glowing lava.",
  "factionId": 1,
  "rarityId": 3,
  "attack": 9,
  "defense": 11
}
```

| Field | Required | Rule |
|---|---|---|
| `name` | yes | 1 to 100 characters; unique, ignoring case |
| `description` | no | up to 300 characters |
| `imageUrl` | yes | path without width and extension, `/cards/<faction folder>/<name>`; the three files `-320w.webp`, `-640w.webp` and `-848w.webp` must exist and the folder must match the faction |
| `imageAlt` | yes | 1 to 255 characters |
| `factionId` | yes on create | an existing faction; it cannot change after creation |
| `rarityId` | yes on create | an existing rarity; it cannot change after creation. Wanderer cards belong to Noble Gas and Elect cards to Gem, and the other rarities to the elemental factions |
| `attack`, `defense` | yes | integers, at least 1 (CARD-02), with `attack + defense` equal to the points of the rarity (CARD-03) |

- **Faction and rarity are fixed.** Changing them would change deck limits, trades and the stay of Wanderer cards for copies players already own. To change them, deactivate the card and create a new one. `PUT` with a different `factionId` or `rarityId` is 409 `CARD_FIELD_LOCKED`.
- **What an edit changes.** A new ATK or DEF applies to every copy, also in decks already saved, from the next match. Matches already played and challenges already sent keep the values they were played or sent with (snapshots).
- A new card is active at once and can be drawn from packs from the next opening.

### Faction balance (CARD-06, CARD-07)

The check runs on the active cards of the faction, with the created or edited card counted at its new values.

- **CARD-06.** For each band (35–55%, 30–60%, 25–65%) the share of cards inside it must reach 60%, 80% and 90%.
- **CARD-07.** The average ATK share must be 45%. A difference up to `ATK_SHARE_MEAN_TOLERANCE` (see Open items) is accepted, because ATK and DEF are whole numbers.
- **A change is refused only if it makes the faction worse.** If a band or the average was already outside the rule, a change that leaves it as it is or brings it closer is accepted; a change that moves it further away is refused. This keeps the catalog editable while a faction is out of balance, and never lets it get worse.
- A faction with fewer than 5 active cards is not checked: the bands mean nothing on so few cards.

Response of `GET /backoffice/factions/{factionId}/balance`:

```json
{
  "faction": { "id": 1, "name": "Lava", "inert": false },
  "activeCards": 9,
  "averageAtkShare": 47.6,
  "averageOk": false,
  "bands": [
    { "from": 35.0, "to": 55.0, "required": 60, "actual": 66.7, "ok": true },
    { "from": 30.0, "to": 60.0, "required": 80, "actual": 88.9, "ok": true },
    { "from": 25.0, "to": 65.0, "required": 90, "actual": 88.9, "ok": false }
  ],
  "outsideCards": [ { "id": 1, "name": "Salabladder", "atkShare": 66.7 } ]
}
```

`outsideCards` lists the cards outside the widest band (25–65%).

### Validate without saving

`POST /backoffice/cards/validate` takes the body of the create (with `cardId` too, to check an edit) and always answers 200:

```json
{
  "valid": false,
  "errors": [ { "field": "defense", "code": "CARD_POINTS_MISMATCH" } ],
  "balanceAfter": { "...": "same shape as GET /backoffice/factions/{id}/balance" }
}
```

The backoffice page can call it while the team types, and show the balance of the faction before saving.

### Deactivate and activate

- An inactive card leaves the public catalog and is no longer drawn from packs. Copies already owned stay in the collection and can still be played and traded (CARD-10).
- Deactivating is refused with 409 `CARD_IN_USE` when the card:
  - is in the starter deck (DECK-12);
  - is the last active card of a rarity that a pack on sale or scheduled can draw (otherwise the opening would fail with `PACK_OPENING_FAILED`);
  - is a Wanderer of an event pack on sale or scheduled.
  `details.reasons` lists which apply: `STARTER_DECK`, `LAST_CARD_OF_RARITY`, `EVENT_PACK`.
- Activating a card checks the faction balance like an edit.
- Cards are never deleted: matches, trades and collections refer to them.

## Event packs

| Method | Route | Result |
|---|---|---|
| GET | `/backoffice/event-packs` | paginated list, newest event first; filter `status` |
| GET | `/backoffice/event-packs/{packTypeId}` | one event pack |
| POST | `/backoffice/event-packs` | creates an event pack, 201 |
| PUT | `/backoffice/event-packs/{packTypeId}` | edits an event pack |
| DELETE | `/backoffice/event-packs/{packTypeId}` | cancels an event pack that has not started, 204 |

### Event pack

```json
{
  "id": 3,
  "name": "Event: Eclipse",
  "shardCost": 300,
  "availableFrom": "2026-12-05T00:00:00Z",
  "availableUntil": "2026-12-12T00:00:00Z",
  "status": "SCHEDULED",
  "eventCards": [ { "id": 61, "name": "Xenopendra" }, { "id": 66, "name": "Cetargos" } ],
  "slots": [
    { "position": 5, "odds": [ { "rarityId": 3, "rarityName": "Soldier", "probability": 84.00 }, { "rarityId": 4, "rarityName": "Champion", "probability": 11.00 }, { "rarityId": 5, "rarityName": "Elect", "probability": 1.50 }, { "rarityId": 6, "rarityName": "Wanderer", "probability": 3.50 } ] }
  ],
  "packsOpened": 0
}
```

- `status` is computed: `SCHEDULED` before `availableFrom`, `ON_SALE` between the two dates, `ENDED` after `availableUntil`, `CANCELLED` when it was cancelled before the start (`pack_type.is_active = false`).
- The example shows only slot 5; the response has all 5 slots.

### Create

```json
{
  "name": "Event: Eclipse",
  "availableFrom": "2026-12-05T00:00:00Z",
  "availableUntil": "2026-12-12T00:00:00Z",
  "eventCardIds": [61, 66]
}
```

- The client sends only name, dates and Wanderer cards. The server sets the rest from the rules: `kind` `EVENT`, price `PACK_PRICE` (PACK-04) and the 5 slots with the event odds of PACK-05.
- `name`: 1 to 100 characters. `availableFrom` must be in the future and before `availableUntil`.
- `eventCardIds`: at least one, all active Wanderer cards, no repetitions (PACK-03, PACK-06).
- **One event at a time (PACK-03).** The window cannot overlap the window of another event pack that is not cancelled: 409 `EVENT_OVERLAP`, with the other pack in `details`.

### Edit, stop and cancel

- **Before the start** everything in the create body can change, with the same checks.
- **While on sale** only `availableUntil` can change, and not to a moment already past. Changing name, start or cards is 409 `EVENT_ALREADY_STARTED`. To stop the sale at once, set `availableUntil` to now: the status becomes `ENDED` from the next request.
- **After the end** nothing can change: 409 `EVENT_ENDED`.
- **`DELETE`** cancels an event that has not started: it stays in the list with status `CANCELLED` and never goes on sale. An event that started is 409 `EVENT_ALREADY_STARTED`: its openings stay in the players' history.
- The Wanderer guarantee count carries over from one event to the next (PACK-10): no backoffice action resets it.

## Shards

| Method | Route | Result |
|---|---|---|
| POST | `/backoffice/players/{username}/shards` | credits Shards to a Summoner, 200 |

Body `{ "amount": 30000 }`, with `amount` a positive integer. The response is `{ "username", "amount", "shardBalance" }`, with the balance after the grant. The grant is a `shard_transaction` with reason `ADMIN_GRANT` (see [03-packs-shards.md](03-packs-shards.md)); it cannot take Shards away. Errors: 400 `VALIDATION_FAILED` (`FIELD_REQUIRED`, `AMOUNT_INVALID`), 404 `PLAYER_NOT_FOUND`, 409 `SHARD_BALANCE_LIMIT` when the balance would pass the largest supported value.

Accounts with role `ADMIN` also get `ADMIN_REFILL` transactions, after login and after each pack they open, that bring their own balance back to 300,000 Shards, so the team can open packs while testing.

## Error codes

| Code | HTTP | When |
|---|---|---|
| `VALIDATION_FAILED` | 400 | a field is missing or invalid; `fieldErrors` holds the codes below |
| `CARD_NOT_FOUND` | 404 | the card does not exist |
| `CARD_NAME_TAKEN` | 409 | another card has the same name |
| `CARD_FIELD_LOCKED` | 409 | an edit changes faction or rarity |
| `CARD_UNBALANCED` | 409 | the change makes the faction balance worse; `details` holds the balance after the change |
| `CARD_IN_USE` | 409 | the card cannot be deactivated; `details.reasons` says why |
| `FACTION_NOT_FOUND` | 404 | the faction of `GET /backoffice/factions/{factionId}/balance` does not exist |
| `EVENT_PACK_NOT_FOUND` | 404 | the event pack does not exist, or it is the standard pack |
| `EVENT_OVERLAP` | 409 | the window overlaps another event |
| `EVENT_ALREADY_STARTED` | 409 | the change is not allowed after the start |
| `EVENT_ENDED` | 409 | the event is over |

`fieldErrors` codes: `FIELD_REQUIRED`, `CARD_NOT_FOUND` (an `eventCardIds` item), `CARD_NAME_TOO_LONG`, `CARD_DESCRIPTION_TOO_LONG`, `CARD_ATTACK_TOO_LOW`, `CARD_DEFENSE_TOO_LOW`, `CARD_POINTS_MISMATCH`, `CARD_FACTION_RARITY_MISMATCH`, `CARD_IMAGE_NOT_FOUND`, `CARD_IMAGE_FACTION_MISMATCH`, `CARD_IMAGE_ALT_TOO_LONG`, `FACTION_NOT_FOUND`, `RARITY_NOT_FOUND`, `EVENT_NAME_TOO_LONG`, `EVENT_START_IN_PAST`, `EVENT_WINDOW_INVALID`, `EVENT_END_IN_PAST`, `EVENT_CARDS_REQUIRED`, `EVENT_CARD_NOT_WANDERER`, `EVENT_CARD_INACTIVE`, `EVENT_CARD_DUPLICATED`.

## Implemented behaviour

Every route of this contract is implemented.

### Cards

- **Order of the checks.** Field errors first (400 `VALIDATION_FAILED`, all of them together), then `CARD_FIELD_LOCKED`, then `CARD_NAME_TAKEN`, then `CARD_UNBALANCED` (409). Text fields are trimmed; an empty `description` is saved as `null`.
- **List.** `GET /backoffice/cards` takes `active=true|false` to show only active or inactive cards. `attack`, `defense` and `atkShare` sort from the highest; ties are broken by id. Another `sort` is 400 `VALIDATION_FAILED` with `SORT_INVALID`.
- **Images.** `imageUrl` must be `/cards/<folder>/<name>` (lower-case letters, digits and hyphens) and the three widths must be in `static/cards`. The folder of a faction is its name in lower case with spaces as hyphens (`noble-gas`).
- **Balance.** `ATK_SHARE_MEAN_TOLERANCE` is 1 point (`app.cards.atk-share-mean-tolerance`) and the minimum is 5 active cards (`app.cards.balance-min-cards`). The balance response also has `checked`: `false` when the faction has too few active cards to be checked. Editing an inactive card does not check the balance, since it does not count; activating it does.
- **`/validate`.** Conflicts are reported in `errors` like field errors: `CARD_FIELD_LOCKED` on `factionId` or `rarityId`, `CARD_NAME_TAKEN` on `name`, `CARD_UNBALANCED` on `attack`. `balanceAfter` is `null` when the faction or the rarity is unknown.
- **Deactivating.** `LAST_CARD_OF_RARITY` is not checked for Wanderer cards, since event packs draw them from their own list (`EVENT_PACK`). Activating an active card, or deactivating an inactive one, is 204 and changes nothing.

### Event packs

- **Price and odds.** The price is the `shardCost` of the standard pack of V2 (`PACK_PRICE`, 300), so it never differs from it. The odds of the 5 slots are the "Event pack" column of PACK-05. The slot shape is the one of `GET /packs`: `odds` items have `rarityId`, `rarityName` and `probability`.
- **Edit.** A field left out of the `PUT` body keeps its value, so `{"availableUntil": "<now>"}` alone stops an event on sale. Before the start the changed fields get the checks of a create; a new `availableFrom` must be in the future.
- **Stopping an event on sale.** An `availableUntil` up to one minute in the past (such as "now" sent by the browser) is read as now; further in the past is 400 `EVENT_END_IN_PAST`. Only an extension is checked against the next event: shortening cannot create an overlap.
- **Cancelled events.** A cancelled event cannot change: 409 `EVENT_ENDED`, as an event that is over. `DELETE` on a cancelled event is 204 and changes nothing. Cancelled events leave the shop (`GET /packs/{id}` is 404) but stay in this list.
- **List.** Sorted by `availableFrom`, the latest first. `status` is one of `SCHEDULED`, `ON_SALE`, `ENDED`, `CANCELLED`; another value is 400 `VALIDATION_FAILED`.
- **Not handled.** Two admins creating overlapping events at the same moment could both pass the check: the database has no constraint against overlapping windows.

## Open items

- **`ATK_SHARE_MEAN_TOLERANCE`.** CARD-07 asks for the smallest possible difference from 45% but sets no number. Proposed: 1 point. It must be added to `parameters.md`.
- **The three Captive cards at 67% ATK** (Salabladder, Sparkit, Lumivora) put Lava, Electro and Matte outside the 25–65% band of CARD-06. With the "never worse" rule the backoffice stays usable on those factions, but they stay out of balance until the cards are changed.
- **Factions with few cards.** The balance check is skipped under 5 active cards. Proposed value; it can become a parameter.
- **Audit.** The schema keeps no history of backoffice changes beyond `card.updated_at`. A `backoffice_log` table can be added if the teachers ask who changed what.
