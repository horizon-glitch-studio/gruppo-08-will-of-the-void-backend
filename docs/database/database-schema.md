# Will of the Void – Database schema

The database runs on PostgreSQL 17 and has 31 tables, split into 8 views. Each view shows one area of the game and the relationships between its tables.

The current PostgreSQL export is [`dump_database.sql`](dump_database.sql). It contains the schema, indexes, constraints, seed data and Flyway history; it is a snapshot, not a migration or a schema-only export. [`V1__init.sql`](../../api/src/main/resources/db/migration/V1__init.sql) creates the initial schema, and the numbered migrations in the same directory build the current database. Once applied, a migration is never edited: every later change goes into a new `V__.sql` migration.

## Migration history

The live database is built from `V1__init.sql` and the migrations that follow it:

| Migration | Change |
| --- | --- |
| `V1__init.sql` | Creates the 31-table initial schema. |
| `V2__reference_data.sql` | Adds factions, faction advantages, rarities and the standard pack configuration. |
| `V3__initialize_season_and_email_bonus.sql` | Starts the first four-week season and adds the `EMAIL_BONUS` transaction rule and uniqueness constraint. |
| `V4__track_player_activity.sql` | Adds `last_active_at` and `comeback_eligible` for activity and comeback-bonus rules. |
| `V5__add_cards_slot_1.sql` | Adds card image-alt text and seeds the first set of cards. |
| `V6__seed_avatars.sql` | Seeds the initial selectable avatars. |
| `V7__admin_grant_shards.sql` | Adds `ADMIN_GRANT` and `ADMIN_REFILL` Shard transaction reasons and their constraints. |
| `V8__add_starter_deck.sql` | Adds starter-deck catalog data and gives every existing player a starter deck and its cards. |
| `V9__replace_avatar_assets_with_webp.sql` | Converts avatar asset paths to WebP-ready bases and adds two more avatars. |
| `V10__add_deck_cover_card.sql` | Adds `deck.cover_card_id` and an on-delete-set-null foreign key to `card`. |
| `V11__add_automatic_defense_setting.sql` | Adds `player_settings.automatic_defense`, defaulting to `true`. |
| `V12__add_preferred_attack_deck.sql` | Adds `player.attack_deck_id` and its foreign key to the preferred attack deck. |
| `V13__add_cards_slot_2.sql` | Seeds the second set of cards and their image metadata. |

| Area | Tables | Contents |
| --- | --- | --- |
| [1 · Player, Shards and notifications](#1--player-shards-and-notifications) | `player`, `avatar`, `player_settings`, `player_token`, `shard_transaction`, `notification` | The account with its avatar, settings and tokens, every Shard income or expense with its origin, and the notifications shown when the player comes back. |
| [2 · Collection and decks](#2--collection-and-decks) | `collection_card`, `memory_archive`, `deck`, `deck_card` | The cards each player owns, the departed Wanderers, and the saved decks with their cards. |
| [3 · Catalog and packs](#3--catalog-and-packs) | `faction`, `faction_advantage`, `rarity`, `card`, `starter_deck_card`, `pack_type`, `pack_slot`, `pack_slot_rarity`, `event_pack_card`, `pack_opening`, `pack_opening_card`, `pack_guarantee` | The card catalog with factions, advantages and rarities, the starter deck, the pack types with the rarity probabilities of each slot and the Wanderer cards of each event, the history of opened packs and each player's guarantee counters. |
| [4 · Trades](#4--trades) | `trade`, `trade_card` | Trades between two players, with the cards offered and requested. |
| [5 · Battles](#5--battles) | `battle`, `battle_log` | Battles in every mode (FRIEND, QUICK, RANKED) with result, energy and trophies, and the turn-by-turn log kept apart. |
| [6 · Matchmaking](#6--matchmaking) | `opponent_list`, `opponent_list_entry` | The saved list of 5 opponents per mode, and the battle played against each of them. |
| [7 · Friendships](#7--friendships) | `friendship` | Friend requests and accepted friendships. |
| [8 · Seasons](#8--seasons) | `season`, `season_result` | The 4-week ranked seasons and, for each player, the trophies before and after the end-of-season reset with their final rank. The end-of-season reward and the Orbit rewards are rows of `shard_transaction` (view 1). |

## How to read the diagrams

The diagrams are written in [Mermaid](https://mermaid.js.org/syntax/entityRelationshipDiagram.html), so GitHub draws them directly from this file and they are edited as text.

- **Every table** lists its columns with type and keys: **PK** primary key, **FK** foreign key, **UK** unique.
- **A table described in another view** shows only the linked columns, and the first one says which view describes it.
- **The label on a line** reads as a sentence from the first table to the second: *player saves deck*.

The symbol at each end of a line says how many rows of that table match one row of the table at the other end:

| Symbol | Mermaid | Meaning |
| --- | --- | --- |
| two bars | `\|\|` | exactly one |
| circle + bar | `\|o` / `o\|` | zero or one |
| crow's foot + bar | `\|{` / `}\|` | one or more |
| crow's foot + circle | `o{` / `}o` | zero or more |

In the relationship tables below, the **Cardinality** column reads from parent to child: "1 → 0..N" means that one parent row matches zero or more child rows.

## 1 · Player, Shards and notifications

Everything starts from `player`: the avatars a player can choose are in `avatar`, the account settings synced with the account are in `player_settings`, the tokens for email verification, password reset and login refresh are in `player_token`, every change to the Shard balance is recorded with its origin in `shard_transaction`, and what happens while the player is offline ends up in `notification`.

```mermaid
erDiagram
    avatar |o--o{ player : "pictures"
    player ||--o| player_settings : "configures"
    player ||--o{ player_token : "owns"
    player ||--o{ shard_transaction : "records"
    player ||--o{ notification : "receives"
    deck |o--o| player : "defends with"
    deck |o--o| player : "preferred attack"
    player |o--o{ player : "invited"
    pack_opening |o--o| shard_transaction : "payment"
    player |o--o| shard_transaction : "invite bonus"
    season |o--o{ shard_transaction : "season or orbit reward"
    battle |o--o{ notification : "attack"
    trade |o--o{ notification : "trade result"
    card |o--o{ notification : "Wanderer left"
    friendship |o--o{ notification : "friend request"
    player {
        bigint id PK
        varchar(50) username UK
        varchar(255) email UK
        varchar(255) password_hash
        varchar(10) role
        timestamptz email_verified_at
        smallint avatar_id FK
        bigint defense_deck_id FK, UK
        bigint attack_deck_id FK, UK
        int shard_balance
        int trophies
        timestamptz last_daily_bonus_at
        timestamptz last_active_at
        boolean comeback_eligible
        varchar(64) timezone
        timestamptz timezone_changed_at
        timestamptz protected_until
        varchar(20) invite_code UK
        bigint invited_by_id FK
        int version
        timestamptz created_at
        timestamptz deleted_at
    }
    avatar {
        smallint id PK
        varchar(50) name UK
        varchar(255) image_url
        smallint sort_order UK
        boolean is_active
    }
    player_settings {
        bigint player_id PK, FK
        boolean reduce_motion
        boolean reduce_transparency
        boolean show_text_labels
        boolean automatic_defense
        timestamptz updated_at
    }
    player_token {
        bigint id PK
        bigint player_id FK
        varchar(20) type
        varchar(64) token_hash UK
        timestamptz created_at
        timestamptz expires_at
        timestamptz used_at
    }
    shard_transaction {
        bigint id PK
        bigint player_id FK
        int amount
        varchar(30) reason
        bigint pack_opening_id FK, UK
        bigint invited_player_id FK, UK
        int season_id FK
        smallint orbit
        timestamptz created_at
    }
    notification {
        bigint id PK
        bigint player_id FK
        varchar(30) type
        bigint battle_id FK
        bigint trade_id FK
        bigint card_id FK
        bigint friendship_id FK
        boolean is_read
        timestamptz created_at
    }
    deck {
        bigint id PK "described in view 2"
        varchar(100) name
    }
    pack_opening {
        bigint id PK "described in view 3"
    }
    battle {
        bigint id PK "described in view 5"
    }
    trade {
        bigint id PK "described in view 4"
    }
    card {
        bigint id PK "described in view 3"
        varchar(100) name UK
    }
    friendship {
        bigint id PK "described in view 7"
    }
    season {
        int id PK "described in view 8"
    }
```

| Relationship | Cardinality | Meaning |
| --- | --- | --- |
| avatar → player.avatar_id | 0..1 → 0..N | The avatar chosen by the player. Empty means the default avatar, shown by the frontend. |
| player → player_settings.player_id | 1 → 0..1 | The player's settings, one row per player: `player_id` is both primary and foreign key. The row is created at registration with the default values, and deleted with the player. |
| player → player_token.player_id | 1 → 0..N | Email verification, password reset and JWT refresh tokens. Only the SHA-256 hash of the token is stored (`token_hash`, UNIQUE); `used_at` marks a token already used. |
| player → shard_transaction.player_id | 1 → 0..N | Every Shard income or expense is a row. The balance in `player` is the sum of the transactions, updated in the same database transaction. |
| player → notification.player_id | 1 → 0..N | Notifications shown when the player comes back: the welcome-back bonus, attacks received, challenge requests, trade results, departed Wanderers, friend requests. |
| deck → player.defense_deck_id | 0..1 → 0..1 | The foreign key lives in `player`. Empty means no defense deck, so the player cannot attack in Ranked. UNIQUE: a deck defends at most one player. |
| deck → player.attack_deck_id | 0..1 → 0..1 | The foreign key lives in `player`. Empty means no preferred attack deck. UNIQUE: a deck is preferred by at most one player. |
| player → player.invited_by_id | 0..1 → 0..N | A relationship of the table with itself: who invited whom. A player can invite many others; each has at most one inviter. |
| pack_opening → shard_transaction.pack_opening_id | 0..1 → 0..1 | The payment for a pack: one opening produces one transaction. |
| season → shard_transaction.season_id | 0..1 → 0..N | The season a SEASON_REWARD or an ORBIT_REWARD belongs to. `uq_shard_orbit_reward` on player + season + `orbit` gives at most one reward for each Orbit reached in a season. The partial unique index `uq_shard_season_reward` on player + season gives each player at most one reward per season. |
| player → shard_transaction.invited_player_id | 0..1 → 0..1 | The invite bonus, linked to the invited friend. UNIQUE: each invited player triggers the bonus once, when they have verified their email and played 10 battles against different opponents, in any mode. |
| battle → notification.battle_id | 0..1 → 0..N | The battle behind an "attack received" notification, or the challenge request received, accepted, rejected, expired or cancelled. |
| trade → notification.trade_id | 0..1 → 0..N | The trade that was received, accepted, rejected, cancelled, expired or failed. |
| card → notification.card_id | 0..1 → 0..N | The Wanderer that left the ship. |
| friendship → notification.friendship_id | 0..1 → 0..N | The friend request received or accepted. ON DELETE CASCADE: when a request is rejected or a friend removed, the row is deleted and so are its notifications. |

Seven columns of `player` are not relationships but support game rules: `protected_until` (protection after 5 RANKED attacks received in 24 hours, see view 6), `last_daily_bonus_at`, `last_active_at`, `comeback_eligible`, `timezone` and `timezone_changed_at` (daily bonus and activity tracking) and `deleted_at` (soft delete: on deletion, username and email are anonymised).

**Activity tracking.** `last_active_at` records the last authenticated request, with writes throttled to at most once per hour. A successful login or refresh also records activity. `comeback_eligible` preserves a return after the inactivity threshold has been crossed, even if another authenticated request updates `last_active_at` before the player claims rewards. Existing players are initialized from `last_daily_bonus_at`, or `created_at` if they have never received a daily bonus. Refreshing a token does not claim a bonus.

**Username and email are unique ignoring case.** The uniqueness is given by two expression indexes, `uq_player_username_lower` and `uq_player_email_lower` on `lower(...)`, so `Mario@mail.com` and `mario@mail.com` cannot both exist. The diagram marks the two columns as UK.

**Shards and trophies are changed with atomic UPDATEs.** A player's trophies change when someone else attacks them, so the `player` row is updated by requests the player does not control. To avoid lost updates and conflicts, `shard_balance` and `trophies` are never written through the JPA entity: they change only with statements such as `UPDATE player SET shard_balance = shard_balance - :cost WHERE id = :id AND shard_balance >= :cost`, and the service checks that one row was updated. In the entity the two columns are mapped with `@Column(insertable = false, updatable = false)`. The service also clamps the Elo result at 0, because `trophies >= 0` is a CHECK constraint. `version` (optimistic locking) protects only the profile data.

**`shard_transaction` is consistent with its reason.** A CHECK constraint ties each reason to its columns: PACK_PURCHASE has `pack_opening_id` and a negative amount, INVITE_BONUS has `invited_player_id` and a positive amount, SEASON_REWARD has `season_id` and a positive amount, ORBIT_REWARD has `season_id`, `orbit` (2 to 4) and a positive amount, and REGISTRATION_BONUS, DAILY_BONUS, COMEBACK_BONUS, EMAIL_BONUS, ADMIN_GRANT and ADMIN_REFILL have none of these columns and a positive amount. `ADMIN_GRANT` records Shards credited through the ADMIN-only backoffice route. `ADMIN_REFILL` tops every ADMIN account back up to at least 300,000 Shards on login and after pack purchases. The partial unique indexes `uq_shard_registration_bonus` and `uq_shard_email_bonus` allow only one registration bonus and one email verification bonus per player.

**The daily bonus follows the player's day, not the server's.** `timezone` holds the player's IANA time zone (for example `Europe/Rome`), read from the browser at registration and checked by the backend. The time always comes from the server clock, converted to the player's time zone, so changing the computer clock does not give a second bonus. A single atomic UPDATE sets `last_daily_bonus_at` only if the last bonus fell on an earlier day in the player's calendar, `(last_daily_bonus_at AT TIME ZONE timezone)::date < (now() AT TIME ZONE timezone)::date`; if one row was updated, the service adds the DAILY_BONUS transaction. The new bonus is therefore available from midnight in the player's time zone.

**The time zone can change once a month.** Otherwise a player could move their time zone forward to start the next day early and collect an extra bonus. The time zone set at registration does not count as a change; after that, an atomic UPDATE changes it only if `timezone_changed_at` is empty or at least 30 days old, and sets `timezone_changed_at` to now. At most, changing the time zone gives one extra bonus a month.

**Avatars are files, the database keeps the reference.** The 14 initial preset avatars are static WebP files in five widths (96, 160, 240, 320 and 640 pixels) in `api/src/main/resources/static/avatars/`, served by Spring Boot. `avatar.image_url` stores only the relative base path, such as `/avatars/avatar-01`, without a width or extension, so a change of domain does not break it, as for `card.image_url`. The frontend reads the active avatars, ordered by `sort_order`, from `GET /api/v1/avatars`, and appends `-96w.webp`, `-160w.webp`, `-240w.webp`, `-320w.webp` or `-640w.webp` to build the `srcset`. An avatar is never deleted: `is_active = false` hides it from the choice, and players who already use it keep it. New avatars, for example for an event, are new rows added with a Flyway migration.

**Card images are files too, in three widths.** The card images are copied from the `assets/cards/slot-1/webp` folder of the rules repository into `api/src/main/resources/static/cards/`, one folder per faction (`lava`, `electro`, `radio`, `ice`, `metal`, `matte`, `gem`, `noble-gas`), and served by Spring Boot without authentication. Every card has three files, 320, 640 and 848 pixels wide: `/cards/lava/basaltaur-320w.webp`, `-640w.webp` and `-848w.webp`. `card.image_url` stores the path without the width and the extension, such as `/cards/lava/basaltaur`, and the frontend builds the `srcset` from it, so the browser downloads the width the device needs. `card.image_alt` is the alternative text of the image, which the frontend uses as `alt`. The lore images are not here: the frontend keeps them and generates their sizes at build time.

**Settings are synced with the account.** `player_settings` keeps the accessibility options as booleans, so they follow the player on every browser and device. Each column says what happens when it is true: `reduce_motion` reduces animations, `reduce_transparency` replaces transparent surfaces with solid ones, `show_text_labels` writes faction, rarity and advantages as text next to their colour or icon, for players who do not tell colours apart easily. It is a separate table so that changing a setting never conflicts with the optimistic locking (`version`) of the profile, and a new setting is just a new column.

**Comeback bonus.** A player who returns after at least 7 days without an authenticated request gets a comeback bonus worth 3 daily bonuses, at most once every 30 days, on top of the daily bonus of that day. `comeback_eligible` records that the inactivity threshold was crossed; the cooldown is checked against the player's last COMEBACK_BONUS row in `shard_transaction`. The player row is locked so simultaneous logins or claims cannot grant the reward twice. The player also receives a COMEBACK_BONUS notification, which can mention a season reset that happened while they were away (`season_result`). The three values (7 days, 3 daily bonuses, 30 days) are backend settings.

For normal accounts, phase 1 Shards come from seven gameplay sources: the registration bonus, the email verification bonus, the daily login bonus, the comeback bonus, the invite bonus, the season reward and the Orbit reward. They are spent on packs. ADMIN accounts also have a testing balance floor.

**Every gameplay bonus is a multiple of the daily bonus.** The daily bonus is the only gameplay amount in Shards; every other gameplay reward is the daily bonus times a multiplier, so changing one value keeps the whole economy in proportion. All of them are backend settings, and `shard_transaction.amount` stores the Shards actually given, so past rows stay correct when a multiplier changes.

| Reason | Amount | When |
| --- | --- | --- |
| DAILY_BONUS | the daily bonus (to be defined) | First login of the day, in the player's time zone |
| REGISTRATION_BONUS | multiplier to be defined × daily bonus | Once, at registration |
| EMAIL_BONUS | multiplier to be defined × daily bonus | Once, when the player verifies their email |
| COMEBACK_BONUS | 3 × daily bonus (to be tested) | Login after at least 7 days of absence, at most once every 30 days |
| INVITE_BONUS | multiplier to be defined × daily bonus | When the invited player has verified their email and played 10 battles against different opponents |
| ORBIT_REWARD | multiplier to be defined × daily bonus | The first time in a season that the player reaches a higher Orbit (view 8) |
| SEASON_REWARD | 1 to 10 × daily bonus, by Orbit (to be tested) | End of season, for players with at least one RANKED battle in it (view 8) |
| ADMIN_REFILL | difference up to 300,000 Shards | Login or pack purchase when an ADMIN balance is below the testing floor |
| ADMIN_GRANT | amount supplied by an ADMIN | Manual credit through the backoffice endpoint |

The amounts still to be defined have placeholder values in the backend settings until the rules set them.

## 2 · Collection and decks

Owned cards are stored in `collection_card` as quantities (one row per player and card), expired Wanderers move to `memory_archive`, and decks list their cards in `deck_card`.

```mermaid
erDiagram
    player ||--o{ collection_card : "owns"
    card ||--o{ collection_card : "is collected"
    player ||--o{ memory_archive : "remembers"
    card ||--o{ memory_archive : "departed"
    player ||--o{ deck : "saves"
    deck ||--|{ deck_card : "contains"
    card ||--o{ deck_card : "used in"
    collection_card {
        bigint player_id PK, FK
        bigint card_id PK, FK
        int quantity
        timestamptz acquired_at
        timestamptz expires_at
    }
    memory_archive {
        bigint id PK
        bigint player_id FK
        bigint card_id FK
        timestamptz arrived_at
        timestamptz departed_at
    }
    deck {
        bigint id PK
        bigint player_id FK
        bigint cover_card_id FK
        varchar(100) name
        varchar(12) status
        timestamptz created_at
        timestamptz updated_at
    }
    deck_card {
        bigint deck_id PK, FK
        bigint card_id PK, FK
        int quantity
    }
    player {
        bigint id PK "described in view 1"
        varchar(50) username UK
    }
    card {
        bigint id PK "described in view 3"
        varchar(100) name UK
    }
```

| Relationship | Cardinality | Meaning |
| --- | --- | --- |
| player → collection_card.player_id | 1 → 0..N | The cards on board the player's ship. Extra copies increase `quantity` instead of adding rows. |
| card → collection_card.card_id | 1 → 0..N | The same card can be in many players' collections. With the relationship above, it forms a many-to-many between players and cards. |
| player → memory_archive.player_id | 1 → 0..N | The player's departed Wanderers: visible but not playable. |
| card → memory_archive.card_id | 1 → 0..N | The same Wanderer can leave and come back several times: each stay is a row, so the key is an `id`. |
| player → deck.player_id | 1 → 0..N | A player can save any number of decks; each deck has one owner. Deck names are unique per player (`uq_deck_player_name`). |
| card → deck.cover_card_id | 0..N → 0..1 | A card can be the cover of many decks, while a deck has at most one cover card. Deleting or removing a cover card sets the column to null. |
| deck → deck_card.deck_id | 1 → 1..N | The deck's cards with their copies. Deleting a deck deletes its rows. |
| card → deck_card.card_id | 1 → 0..N | A card can appear in many decks. With the relationship above, it forms a many-to-many between decks and cards. |

A Wanderer's life cycle uses two tables. When found in a pack it enters `collection_card` with `acquired_at` set to the arrival time and `expires_at` 7 days later. A Wanderer always has quantity 1: if it is found again while still on board, only `expires_at` moves forward by 7 days, and `acquired_at` stays the same. Two CHECK constraints enforce this: `expires_at IS NULL OR quantity = 1` and `expires_at > acquired_at`. When it expires, a scheduled job moves it to `memory_archive` (copying `acquired_at` into `arrived_at`), invalidates the decks that used it and creates a notification.

**When `deck.status` is recomputed.** The status is stored so it does not have to be computed on every read, and it is recomputed in three cases: a card is edited in the backoffice, a Wanderer departs, and a trade is accepted. In the last case, if a player trades away cards used in one of their decks, including the defense deck, that deck becomes INVALID and the player receives a DECK_INVALID notification.

## 3 · Catalog and packs

Every card has a faction and a rarity. The game rules (faction advantages, rarity limits, starter deck, pack contents) live in tables that the backoffice can edit, not in the code.

```mermaid
erDiagram
    faction ||--o{ faction_advantage : "prevails"
    faction ||--o{ faction_advantage : "yields"
    faction ||--o{ card : "groups"
    rarity ||--o{ card : "ranks"
    card ||--o| starter_deck_card : "starter deck"
    pack_type ||--|{ pack_slot : "has slots"
    pack_slot ||--|{ pack_slot_rarity : "can give"
    rarity ||--o{ pack_slot_rarity : "drawn with"
    pack_type ||--o{ event_pack_card : "offers"
    card ||--o{ event_pack_card : "is offered in"
    pack_type ||--o{ pack_opening : "is opened"
    player ||--o{ pack_opening : "opens"
    pack_opening ||--|{ pack_opening_card : "draws"
    card ||--o{ pack_opening_card : "is drawn"
    player ||--o| pack_guarantee : "counts"
    faction {
        int id PK
        varchar(50) name UK
        boolean is_inert
    }
    faction_advantage {
        int dominant_faction_id PK, FK
        int dominated_faction_id PK, FK
        varchar(8) type
        int value
    }
    rarity {
        int id PK
        varchar(50) name UK
        int sort_order UK
        int total_points
        int max_copies_per_deck
        int max_per_deck
        int duration_days
        boolean is_tradeable
    }
    card {
        bigint id PK
        varchar(100) name UK
        text description
        varchar(255) image_url
        varchar(255) image_alt
        int faction_id FK
        int rarity_id FK
        smallint attack
        smallint defense
        boolean is_active
        timestamptz updated_at
    }
    starter_deck_card {
        bigint card_id PK, FK
        int quantity
    }
    pack_type {
        int id PK
        varchar(100) name
        varchar(8) kind
        int shard_cost
        boolean is_active
        timestamptz available_from
        timestamptz available_until
    }
    pack_slot {
        int pack_type_id PK, FK
        smallint position PK
    }
    pack_slot_rarity {
        int pack_type_id PK, FK
        smallint position PK, FK
        int rarity_id PK, FK
        numeric probability "numeric(5,2)"
    }
    event_pack_card {
        int pack_type_id PK, FK
        bigint card_id PK, FK
    }
    pack_opening {
        bigint id PK
        bigint player_id FK
        int pack_type_id FK
        int shards_spent
        varchar(10) guarantee
        timestamptz created_at
    }
    pack_guarantee {
        bigint player_id PK, FK
        smallint packs_without_champion
        smallint standard_packs_without_elect
        smallint event_packs_without_wanderer
    }
    pack_opening_card {
        bigint pack_opening_id PK, FK
        bigint card_id PK, FK
        int quantity
    }
    player {
        bigint id PK "described in view 1"
        varchar(50) username UK
    }
```

| Relationship | Cardinality | Meaning |
| --- | --- | --- |
| faction → card.faction_id | 1 → 0..N | Every card belongs to one of the 8 factions: the 6 elemental ones (Lava, Electro, Radio, Ice, Metal, Matte) and the 2 inert ones, Gem and Noble Gas. Gem and Noble Gas have `is_inert` = true: no advantage or disadvantage. |
| faction → faction_advantage.dominant_faction_id | 1 → 0..N | The faction that prevails in the clash. |
| faction → faction_advantage.dominated_faction_id | 1 → 0..N | The faction that is overpowered. With the relationship above, it forms a many-to-many of the table with itself: 12 rows, each with a type and a value. Advantages work only in attack: the type is always ATTACK (CHECK constraint) and `value` is the ATK bonus of the dominant creature, 3 by default (to be tested). The column stays so that a new kind of advantage needs only a new CHECK value. A unique index on `LEAST` and `GREATEST` of the two ids (`uq_faction_advantage_pair`) prevents having both A > B and B > A. |
| rarity → card.rarity_id | 1 → 0..N | The card's rarity. `rarity` also stores total points, maximum copies, maximum per deck, duration and whether the card can be traded. |
| card → starter_deck_card.card_id | 1 → 0..1 | The 30 cards of the starter deck, the same for every new player. Each card appears at most once, with its copies in `quantity`. |
| pack_type → pack_slot.pack_type_id | 1 → 1..N | The pack's slots, numbered by `position`. Each slot gives one card, so a pack of 5 cards has 5 slots. |
| pack_type.available_from / available_until | – | The purchase window of an event pack. Both empty for the regular packs, which are always on sale. |
| pack_slot → pack_slot_rarity.(pack_type_id, position) | 1 → 1..N | Composite foreign key: the rarities a slot can give, each with its `probability` in percent. The probabilities of a slot add up to 100. |
| rarity → pack_slot_rarity.rarity_id | 1 → 0..N | The rarity that can come out of the slot. |
| pack_type → event_pack_card.pack_type_id | 1 → 0..N | The Wanderer cards an event pack can contain. Empty for standard packs. |
| card → event_pack_card.card_id | 1 → 0..N | A Wanderer card offered by an event. The same Wanderer can come back in a later event. |
| pack_type → pack_opening.pack_type_id | 1 → 0..N | Every opening refers to one pack type. |
| player → pack_guarantee.player_id | 1 → 0..1 | The player's guarantee counters, one row per player: `player_id` is both primary and foreign key. Created at registration with all counters at 0, deleted with the player. |
| player → pack_opening.player_id | 1 → 0..N | Who opened the pack and how much they paid that day (`shards_spent`). |
| pack_opening → pack_opening_card.pack_opening_id | 1 → 1..N | The cards drawn in that opening. |
| card → pack_opening_card.card_id | 1 → 0..N | A card can be drawn in many openings; two copies in the same pack are one row with `quantity` 2. |

**How a card is drawn.** Every pack has 5 slots and each slot gives one card. For each slot, the rarity is drawn with the probabilities in `pack_slot_rarity`, then the card is chosen at random, with the same probability, among the active cards of that rarity; in an event pack a Wanderer is chosen only among the cards of that event in `event_pack_card`. The rules set these values:

| Slot | Standard pack | Event pack |
| --- | --- | --- |
| 1, 2, 3 | Captive 70%, Conscript 30% | Captive 70%, Conscript 30% |
| 4 | Conscript 75%, Soldier 25% | Conscript 75%, Soldier 25% |
| 5 | Soldier 84%, Champion 12.5%, Elect 3.5% | Soldier 84%, Champion 11%, Elect 1.5%, Wanderer 3.5% |

The probabilities are rows, not code, so the backoffice can change them without a migration; the backend checks that each slot adds up to 100. A probability is greater than 0 and at most 100 (CHECK constraint). In `rarity`, `max_per_deck` and `duration_days` must be greater than 0 when they are set.

**Wanderers are found only during events, one event at a time.** `pack_type.kind` is STANDARD or EVENT. Standard packs are always on sale and have no slot that can give a Wanderer. Each event has its own `pack_type` of kind EVENT, with Wanderer among the rarities of slot 5, its Wanderer cards in `event_pack_card` and a purchase window, `available_from` to `available_until`. The CHECK constraint `chk_pack_kind_window` requires the window for event packs and forbids it for standard ones, and `chk_pack_availability_window` requires the end to come after the start. Only one event is active at a time: the backoffice refuses an active event pack whose window overlaps the window of another active event pack. The backend sells an event pack only inside its window, so no probability has to be changed when an event starts or ends. Every opening points to its `pack_type`, so the history always shows which pack, and which probabilities, a Wanderer came from.

**Guarantees.** They stop long streaks of bad luck. `pack_guarantee` keeps three counters per player:

| Counter | Counts | Guarantee | Reset by |
| --- | --- | --- | --- |
| `packs_without_champion` | every pack, standard and event | after 9 packs without a Champion card or rarer, the 10th pack has one | a Champion, Elect or Wanderer card in any pack |
| `standard_packs_without_elect` | standard packs only | after 49 standard packs without an Elect card, the 50th has one | an Elect card found in a standard pack |
| `event_packs_without_wanderer` | event packs only, carried over from one event to the next | after 49 event packs without a Wanderer card, the 50th has one | a Wanderer card |

A guarantee replaces the card of slot 5 and never adds a card. If more than one applies to the same pack, the rarest wins (Wanderer, then Elect, then Champion), and a Wanderer or an Elect also meets the Champion guarantee. Opening a pack locks the player's `pack_guarantee` row, so two packs opened at the same time cannot both use or both miss the same guarantee, and updates the counters in the same transaction as the opening. `pack_opening.guarantee` records which guarantee, if any, decided slot 5, so the share of rare cards that come from guarantees can be measured. The three thresholds (10, 50 and 50 packs) are backend settings.

The opening history makes it possible to show that the pack probabilities work as declared.

## 4 · Trades

A trade links two players, and every card involved is a row of `trade_card` with its side: OFFER (from proposer to recipient) or REQUEST (from recipient to proposer). Trades such as 3 for 1 or 1 for 5 are just a different number of rows.

```mermaid
erDiagram
    player ||--o{ trade : "proposes"
    player ||--o{ trade : "receives"
    trade ||--|{ trade_card : "contains"
    card ||--o{ trade_card : "is traded"
    trade {
        bigint id PK
        bigint proposer_id FK
        bigint recipient_id FK
        varchar(10) status
        timestamptz created_at
        timestamptz expires_at
        timestamptz closed_at
    }
    trade_card {
        bigint trade_id PK, FK
        bigint card_id PK, FK
        varchar(8) side PK
        int quantity
    }
    player {
        bigint id PK "described in view 1"
        varchar(50) username UK
    }
    card {
        bigint id PK "described in view 3"
        varchar(100) name UK
    }
```

| Relationship | Cardinality | Meaning |
| --- | --- | --- |
| player → trade.proposer_id | 1 → 0..N | Who proposes the trade. |
| player → trade.recipient_id | 1 → 0..N | Who receives it and decides whether to accept it within 48 hours (`expires_at`). |
| trade → trade_card.trade_id | 1 → 1..N | The trade's cards; a trade without cards does not exist. |
| card → trade_card.card_id | 1 → 0..N | The same card can appear in many trades at once: even a single copy can be offered to several players. |

Between the same two players there can be at most one PENDING trade, in either direction: the partial unique index `uq_trade_pending_pair` on `LEAST` and `GREATEST` of the two ids enforces it, as for challenges. Because the same copy can be offered to several players, ownership is checked when the recipient accepts, not when the trade is proposed. Accepting a trade locks the `collection_card` rows involved (`SELECT ... FOR UPDATE`): if two players accept at the same instant, the second one finds the card already transferred and their trade becomes FAILED. Wanderers cannot be traded (`rarity.is_tradeable` = false). A CHECK constraint requires `closed_at` to be empty exactly while the trade is PENDING A scheduled job expires trades after 48 hours. Accepting a trade also recomputes the decks of both players (see view 2).

## 5 · Battles

A single `battle` table serves every mode: FRIEND (against a friend), QUICK and RANKED (against an opponent from the list). The turn-by-turn log is in a separate table, `battle_log`.

**Instant battle or request.** If the opponent has an active, VALID defense deck, the battle is played at once against that deck. Otherwise it becomes a request (status PENDING) that the opponent can accept within 48 hours, choosing their deck at that moment; the challenger's deck is the one they had when sending it, saved in `decks_snapshot`. This holds for FRIEND, QUICK and rematches. RANKED is always instant and requires a valid defense deck from both players, so choosing a deck never gives an advantage there. An INVALID defense deck counts as no defense deck: a player who wants to choose their deck every time can simply remove it.

```mermaid
erDiagram
    player ||--o{ battle : "challenges"
    player ||--o{ battle : "is challenged"
    deck |o--o{ battle : "attack deck"
    deck |o--o{ battle : "opponent deck"
    battle ||--o| battle_log : "logs"
    battle |o--o{ battle : "rematch of"
    battle {
        bigint id PK
        varchar(8) mode
        varchar(10) status
        bigint challenger_id FK
        bigint opponent_id FK
        bigint challenger_deck_id FK
        bigint opponent_deck_id FK
        bigint seed
        varchar(16) outcome
        int challenger_energy
        int opponent_energy
        int challenger_trophies_delta
        int opponent_trophies_delta
        jsonb decks_snapshot
        timestamptz created_at
        timestamptz expires_at
        timestamptz played_at
        bigint rematch_of_id FK
    }
    battle_log {
        bigint battle_id PK, FK
        jsonb turn_log
    }
    player {
        bigint id PK "described in view 1"
        varchar(50) username UK
    }
    deck {
        bigint id PK "described in view 2"
        varchar(100) name
    }
```

| Relationship | Cardinality | Meaning |
| --- | --- | --- |
| player → battle.challenger_id | 1 → 0..N | Who attacks or sends the request. |
| player → battle.opponent_id | 1 → 0..N | The player who defends with their defense deck, or who receives the request and accepts it. |
| deck → battle.challenger_deck_id | 0..1 → 0..N | The attack deck chosen by the challenger. If the deck is deleted the column is emptied, but the battle stays in the history and a pending request still has its copy in `decks_snapshot`. |
| deck → battle.opponent_deck_id | 0..1 → 0..N | The opponent's deck: their defense deck in an instant battle, the deck chosen when accepting a request. Empty while the request is PENDING. Same behaviour on deletion. |
| battle → battle.rematch_of_id | 0..1 → 0..N | A relationship of the table with itself: the battle this one is a rematch of. Rematches exist only in FRIEND and QUICK, where no trophies are at stake, so a battle can have any number of rematches. |
| battle → battle_log.battle_id | 1 → 0..1 | The turn-by-turn log, one row per PLAYED battle. It is a separate table, mapped LAZY, so that the history list does not load every log. Deleting a battle deletes its log. |

**Energy and trophies.** Each player starts a battle with 0 energy. Defeating an opposing card generates energy, and the first player to reach the win threshold of the mode wins (30 in FRIEND and RANKED, 20 in QUICK, still to be tested). If a deck runs out first, each player gets 4 energy per card they still have, the card in play included, and the highest energy wins; equal energy is a draw, and going past the threshold with this bonus does not count as a win by threshold. Thresholds and bonus are backend settings, to be tuned in testing. `challenger_energy` and `opponent_energy` store the final values, bonus included, so they are integers; the end event of `turn_log` records the reason the match ended and the bonus per card used, so old replays stay correct after the bonus is changed. Trophies are the ranking: they are awarded after a RANKED battle. Both players' changes come from the Elo formula with K = 32 (a draw counts 0.5), and what one gains the other loses: between players with the same trophies the winner gets +16 and the loser −16, and beating a stronger player gives more. `challenger_trophies_delta` and `opponent_trophies_delta` store how many each player actually gained or lost, after the floor at 0. The total number of trophies stays constant, except when the loser is already at 0 and cannot go lower: the winner still gains, so a few trophies are added, and the end-of-season reset (view 8) keeps this in check at the top. Trophies are partly reset at the end of each season (see view 8).

A battle keeps everything needed to replay it: the `seed` generated by the server, the copy of both decks (`decks_snapshot`, `jsonb`; a pending request holds only the challenger's deck) and, in `battle_log`, the turn-by-turn log (`turn_log`, `jsonb`). Battles already played stay correct even if a deck or a card changes later.

CHECK constraints on `battle`:

| Constraint | Rule |
| --- | --- |
| chk_battle_different_players | Challenger and opponent are different players. |
| chk_battle_outcome_when_played | `outcome` is set exactly when the status is PLAYED. |
| chk_battle_trophies_ranked_only | The trophy deltas are set only in RANKED. |
| chk_battle_ranked_instant | A RANKED battle is always PLAYED: it is never a request. |
| chk_battle_pending_expiry | A PENDING request has `expires_at` (48 hours after it was sent). |
| chk_battle_has_snapshot | A PENDING or PLAYED battle has `decks_snapshot`, so deleting a deck while a request is waiting does not break it. |
| chk_battle_rematch_not_ranked | `rematch_of_id` is never set in RANKED. |

The partial unique index `uq_battle_pending_pair` allows at most one PENDING request between the same two players, in either direction. A scheduled job sets requests to EXPIRED after 48 hours.

## 6 · Matchmaking

Every player has a saved list of 5 opponents for each mode (QUICK, RANKED): `opponent_list` is the header with the refresh time, `opponent_list_entry` holds the 5 opponents and, once a battle has been played, the battle against each of them.

```mermaid
erDiagram
    player ||--o{ opponent_list : "keeps"
    opponent_list ||--o{ opponent_list_entry : "lists (player_id, mode)"
    player ||--o{ opponent_list_entry : "is offered"
    battle |o--o| opponent_list_entry : "played in"
    opponent_list {
        bigint player_id PK, FK
        varchar(8) mode PK
        timestamptz generated_at
        timestamptz last_refresh_at
    }
    opponent_list_entry {
        bigint player_id PK, FK
        varchar(8) mode PK, FK
        smallint position PK
        bigint opponent_id FK
        int trophies_at_generation
        bigint battle_id FK, UK
    }
    player {
        bigint id PK "described in view 1"
        varchar(50) username UK
    }
    battle {
        bigint id PK "described in view 5"
    }
```

| Relationship | Cardinality | Meaning |
| --- | --- | --- |
| player → opponent_list.player_id | 1 → 0..N | One list per mode: the primary key is player + mode. It stores when the list was generated and when it was last refreshed. |
| opponent_list → opponent_list_entry.(player_id, mode) | 1 → 0..5 | Composite foreign key: the entries belong to that list. The primary key includes the position from 1 to 5, so a list cannot have more than 5 entries. |
| player → opponent_list_entry.opponent_id | 1 → 0..N | The player offered as an opponent, with the trophies they had when the list was generated. A CHECK constraint excludes the player themselves, and `uq_opponent_list_entry_opponent` prevents the same opponent appearing twice in a list. |
| battle → opponent_list_entry.battle_id | 0..1 → 0..1 | The battle played against that opponent. It is set only when the battle is PLAYED: at once for an instant battle, on acceptance for a request. Empty means not played yet, so a rejected or expired request leaves the opponent available. An opponent can be played against only once per list, so trophies cannot be farmed by attacking the same weak player again and again. UNIQUE: a battle belongs to at most one entry. |

The list is stored server-side because the API is stateless: reloading the page does not produce a new list, and the server accepts a battle or a request only against an opponent in the list for that mode whose `battle_id` is still empty (and, thanks to `uq_battle_pending_pair`, with no request already pending). If the list is refreshed while a request is pending and the request is accepted later, the battle is played but no entry is linked. Refreshing the list is limited by a 5-second cooldown measured from `last_refresh_at`, which only stops repeated clicks: the real limit on attacks is the per-opponent rule below, which a refresh cannot bypass. `trophies_at_generation` is for display only: the trophy calculation after a battle always uses the current values.

**Who can be in a list.** The two modes fill the list in different ways:

- **QUICK** holds random players active in the last 7 days, measured by `player.last_active_at`. Players without a defense deck can be offered: against them the battle becomes a request.
- **RANKED** holds players within a range of trophies around the player's own, which narrows as the Orbit rises (Orbits are described in view 8). It never holds the player themselves, players without a VALID defense deck or protected players.

| Orbit of the player | Trophies | Range of the opponents |
| --- | --- | --- |
| 1 | 0 – 199 | ±200 |
| 2 | 200 – 499 | ±150 |
| 3 | 500 – 999 | ±100 |
| 4 | 1000 and more | ±50 |

The range never goes below 0 trophies. If fewer than 5 opponents fall in the range, it is doubled until the list is full. The ranges and the 7 days are backend settings.

**Attack limits and protection.** These rules stop players from farming trophies on the same opponent and from losing many trophies while they are away. They need no extra column: the counts come from the PLAYED rows of `battle` (`challenger_id`, `opponent_id`, `mode`, `played_at`), and the numbers are backend settings that can change without a migration.

| Rule | Value |
| --- | --- |
| Attacks on the same opponent in RANKED | At most 1 every 24 hours |
| Attacks on the same opponent in QUICK | At most 3 every 24 hours |
| Protection starts after | 5 RANKED attacks received in 24 hours |
| Protection lasts | 12 hours (`player.protected_until`) |

The limits add to the rule of one battle per opponent per list, which alone could be bypassed by refreshing the list. FRIEND battles are not counted. Only RANKED attacks start the protection, because QUICK battles cost the defender no trophies. While protected, a player does not appear in new opponent lists and cannot be attacked in RANKED. If a protected player starts a RANKED attack, the protection ends at once (`protected_until` is set to that instant), so nobody can attack others while staying out of reach. The attacks received before the end of a protection are not counted again for the next one. Like the trophies, `protected_until` is changed only with atomic UPDATEs, because it is set by other players' attacks.

## 7 · Friendships

A friendship is a row with the player who sent the request and the one who received it. Any friend can be challenged in FRIEND mode, online or not: if they have no valid defense deck, the challenge waits for them as a 48-hour request (see view 5).

```mermaid
erDiagram
    player ||--o{ friendship : "sends"
    player ||--o{ friendship : "receives"
    friendship {
        bigint id PK
        bigint requester_id FK
        bigint addressee_id FK
        varchar(10) status
        timestamptz created_at
        timestamptz accepted_at
    }
    player {
        bigint id PK "described in view 1"
        varchar(50) username UK
    }
```

| Relationship | Cardinality | Meaning |
| --- | --- | --- |
| player → friendship.requester_id | 1 → 0..N | Who sends the friend request. |
| player → friendship.addressee_id | 1 → 0..N | Who receives it and accepts or rejects it. |

A friendship between A and B is the same as one between B and A. A unique index on `LEAST` and `GREATEST` of the two ids prevents both rows from existing.

Rejecting a request or removing a friend deletes the row, so the status is only PENDING or ACCEPTED, and the same two players can send a new request later. `accepted_at` is set exactly when the status is ACCEPTED (CHECK constraint).

## 8 · Seasons

Ranked play is split into seasons of 4 weeks. At the end of a season the trophies above 1000 are halved, so the ranking keeps its order but the gaps shrink and the top players have to play again to stay on top. Players at 1000 trophies or below are not touched.

```mermaid
erDiagram
    season ||--o{ season_result : "closes with"
    player ||--o{ season_result : "ranks"
    season {
        int id PK
        timestamptz starts_at UK
        timestamptz ends_at
        timestamptz reset_at
    }
    season_result {
        int season_id PK, FK
        bigint player_id PK, FK
        int trophies_before
        int trophies_after
        int final_rank
    }
    player {
        bigint id PK "described in view 1"
        varchar(50) username UK
        int trophies
    }
```

| Relationship | Cardinality | Meaning |
| --- | --- | --- |
| season → season_result.season_id | 1 → 0..N | The results of the season, written when it is reset. |
| player → season_result.player_id | 1 → 0..N | The player's trophies before and after each reset, and their final rank. The primary key is season + player, so a player has one result per season. |

**The reset.** New trophies = 1000 + (trophies − 1000) / 2, only for players above 1000: 1200 becomes 1100, 2000 becomes 1500. Trophies are integers, so the result is rounded to the nearest whole number, with a half rounded up: 1201 becomes 1101 (1100.5 rounded up). In SQL, with integer division, this is `1000 + (trophies - 1000 + 1) / 2`. When `ends_at` has passed, a scheduled job runs in one transaction:

1. It writes a `season_result` row for every player who has not been deleted and played at least one RANKED battle in the season, with the current trophies, the trophies after the reset and the rank among them (`rank() OVER (ORDER BY trophies DESC)`), the same players as the leaderboard.
2. It lowers `player.trophies` of every player above 1000, including those with no RANKED battle in the season, with one atomic UPDATE that applies the formula to the value in the row, so a battle finished at the same instant is not lost.
3. It gives each of these players the season reward: a SEASON_REWARD row in `shard_transaction` with the season's `season_id`, the Shards added to `shard_balance` with an atomic UPDATE, and a SEASON_REWARD notification. Players who played no RANKED battle in the season get nothing, so inactive accounts do not collect Shards.
4. It sets `season.reset_at`, so the same season is never reset twice, and creates the next season.

**Orbits.** Trophies place every player in one of four Orbits, computed from `player.trophies` and never stored: Orbit 1 from 0 to 199 trophies, Orbit 2 from 200 to 499, Orbit 3 from 500 to 999, Orbit 4 from 1000. The first time in a season that a player reaches an Orbit higher than their current one, they receive an ORBIT_REWARD in `shard_transaction` with the season and the Orbit; `uq_shard_orbit_reward` makes it happen once per Orbit and season, even if the player drops and climbs again. The amount is a multiple of the daily bonus, with the multiplier still to be defined. The Orbits also set the range of trophies of the RANKED opponent list (view 6).

**Leaderboard.** There is a global leaderboard and one for each Orbit. Both list players by `player.trophies`, from the most to the fewest, and players with the same trophies share the same position (`rank()`, not `row_number()`). Only players who played at least one RANKED battle in the current season appear: a PLAYED row of `battle` with mode RANKED, the player as challenger or opponent, and `played_at` from the current `season.starts_at`. Deleted players never appear. The Orbit leaderboard filters by the trophy range of the Orbit and ranks the players inside it, so its positions start from 1. The leaderboard is computed when it is read and is not stored; at the end of the season the rank is saved in `season_result.final_rank`.

**Season reward.** The reward depends on the Orbit at the end of the season, before the reset (from `season_result.trophies_before`), and is a multiple of the daily bonus, so it stays in proportion when the Shard amounts are tuned:

| Orbit at season end | Reward |
| --- | --- |
| 1 (0 – 199 trophies) | 1 × daily bonus |
| 2 (200 – 499) | 3 × daily bonus |
| 3 (500 – 999) | 6 × daily bonus |
| 4 (1000 and more) | 10 × daily bonus |

The tiers are backend settings. Because everything happens in the same transaction as the reset, results and rewards always match, and `uq_shard_season_reward` makes a second run of the job fail instead of paying twice.

The three numbers (K = 32, 4 weeks, threshold 1000) are backend settings, not database values, so they can be changed without a migration. With K = 32, an even battle moves 16 trophies, so the threshold is reached after several seasons of steady winning: the reset only concerns the best players.

Two CHECK constraints keep `season` consistent (`ends_at` after `starts_at`, `reset_at` not before `ends_at`), and `chk_season_result_not_increased` ensures that a reset never adds trophies.

## Enumerated values

Enumerated values are `varchar` columns with a CHECK constraint, mapped in Java with `@Enumerated(EnumType.STRING)`. Adding a value means changing the CHECK constraint in a new Flyway migration.

| Column | Allowed values |
| --- | --- |
| player.role | USER, ADMIN (Spring Security adds the `ROLE_` prefix) |
| shard_transaction.reason | REGISTRATION_BONUS, DAILY_BONUS, COMEBACK_BONUS, EMAIL_BONUS, SEASON_REWARD, ORBIT_REWARD, INVITE_BONUS, ADMIN_GRANT, ADMIN_REFILL, PACK_PURCHASE |
| player_token.type | EMAIL_VERIFICATION, PASSWORD_RESET, REFRESH |
| notification.type | ATTACK_RECEIVED, TRADE_RECEIVED, TRADE_ACCEPTED, TRADE_REJECTED, TRADE_CANCELLED, TRADE_EXPIRED, TRADE_FAILED, WANDERER_DEPARTED, DECK_INVALID, INVITE_BONUS, COMEBACK_BONUS, SEASON_REWARD, ORBIT_REWARD, FRIEND_REQUEST_RECEIVED, FRIEND_REQUEST_ACCEPTED, CHALLENGE_RECEIVED, CHALLENGE_ACCEPTED, CHALLENGE_REJECTED, CHALLENGE_EXPIRED, CHALLENGE_CANCELLED |
| deck.status | INCOMPLETE, VALID, INVALID |
| faction_advantage.type | ATTACK (advantages work only in attack) |
| trade.status | PENDING, ACCEPTED, REJECTED, CANCELLED, EXPIRED, FAILED |
| trade_card.side | OFFER, REQUEST |
| battle.mode | FRIEND, QUICK, RANKED |
| battle.status | PENDING, REJECTED, EXPIRED, CANCELLED, PLAYED |
| battle.outcome | CHALLENGER_WIN, OPPONENT_WIN, DRAW |
| opponent_list.mode | QUICK, RANKED |
| pack_type.kind | STANDARD, EVENT |
| pack_opening.guarantee | CHAMPION, ELECT, WANDERER (empty when no guarantee applied) |
| friendship.status | PENDING, ACCEPTED |

## Rules the database does not enforce on its own

Foreign keys only check that a linked row exists, not the game rules. These are checked in the Spring Boot services, inside a transaction.

| Rule | Where it is checked |
| --- | --- |
| The defense deck and the attack deck belong to the player using them | Setting the defense deck, creating a battle |
| A deck does not use more copies than the player owns | Saving a deck, accepting a trade (the decks of both players are recomputed) |
| Valid deck: 30 cards, copy and rarity limits, at most 15 cards of the same elemental faction (Wanderer and Elect cards, already limited by rarity, do not count) | Saving a deck, editing a card in the backoffice, a Wanderer expiring |
| The starter deck is always valid and has no Wanderers | Editing the starter deck or one of its cards in the backoffice |
| Backoffice cards match their rarity: total points correct, Noble Gas cards always Wanderer and Gem cards always Elect | Creating and editing a card |
| The ATK share (ATK divided by the rarity points) of the cards of each faction is spread around 45%: at least 60% of the cards between 35% and 55%, 80% between 30% and 60%, 90% between 25% and 65%, and the average share of the faction as close to 45% as whole numbers allow | Creating and editing a card, checked on all the active cards of its faction |
| Only one event is active at a time: the windows of active EVENT pack types do not overlap | Creating and editing an event in the backoffice |
| The cards drawn follow the slot probabilities, and an event Wanderer comes from `event_pack_card` | Opening a pack |
| The probabilities of each slot add up to 100 | Creating and editing a pack type in the backoffice |
| `event_pack_card` lists only Wanderer cards, and only for EVENT pack types | Creating and editing an event in the backoffice |
| Guarantees are applied and their counters updated as in the table above | Opening a pack, with the `pack_guarantee` row locked |
| Every player has a `pack_guarantee` row | Registration, in the same transaction |
| Card ownership and no duplication in trades | Accepting a trade, with a pessimistic lock |
| Wanderers cannot be traded | Proposing and accepting a trade |
| Comeback bonus only after 7 days of absence and at most once every 30 days | Login or `POST /auth/daily-bonus`, using recorded authenticated activity and the locked `player` row |
| One daily bonus per day in the player's time zone | Logging in or `POST /auth/daily-bonus`, with the player row locked |
| `player.timezone` is a valid IANA time zone | Registration and profile update (`ZoneId.of`) |
| The time zone changes at most once every 30 days | Profile update, with an atomic UPDATE on `timezone_changed_at` |
| Every player has a `player_settings` row | Registration, in the same transaction |
| A player can choose only an active avatar | Profile update, checking `avatar.is_active` |
| Invite bonus only when the invited player has verified their email and played 10 battles against different opponents, in any mode | Saving each battle of an invited player and verifying their email, counting the distinct opponents of their PLAYED battles |
| A challenge request and a trade are accepted within 48 hours | Accepting, checking `expires_at` server-side; a job marks them EXPIRED |
| A battle is instant only if the opponent's defense deck is VALID; RANKED requires a valid defense deck from both players | Starting a battle |
| An opponent list entry gets its `battle_id` only when the battle is PLAYED | Playing an instant battle, accepting a request |
| Opponent list refreshed only after the 5-second cooldown | Refreshing the list, checking `last_refresh_at` |
| A QUICK list holds only players active in the last 7 days; a RANKED list holds only players in the trophy range of the player's Orbit | Generating the opponent list, from `last_active_at` and `trophies` |
| The leaderboard, global and per Orbit, lists only players with a PLAYED RANKED battle in the current season | Reading the leaderboard |
| The season reset rounds to the nearest whole number, a half up | The reset job |
| The same opponent is attacked at most once a day in RANKED and 3 times a day in QUICK | Starting a battle, counting the PLAYED battles of the last 24 hours |
| 5 RANKED attacks received in 24 hours give 12 hours of protection; attacking in RANKED ends it | After each RANKED battle, setting or clearing `protected_until` |
| Protected players are not offered as opponents and cannot be attacked in RANKED | Generating the opponent list, starting a battle |
| Shards and trophies never go below 0 and are not overwritten by stale entities | Atomic UPDATEs only; Elo result clamped at 0 |
| Seasons do not overlap, and each one starts when the previous one ends | Creating a season, in the reset job |
| A season is reset once, after `ends_at` | The reset job, checking that `reset_at` is empty |
| The season reward matches the Orbit at season end | The reset job, from `season_result.trophies_before` |
| The Orbit reward is given the first time a player reaches a higher Orbit in the season | After each RANKED battle that raises the player's trophies |
| A trade can be proposed or accepted only with a verified email, and leaves both players with at least 30 cards (Wanderer and archived cards excluded) | Proposing and accepting a trade |
| A Wanderer found again extends its stay instead of adding a copy | Opening a pack |
| Only event packs (with a purchase window) have a slot that can give a Wanderer | Creating and editing a pack type in the backoffice |
| An event pack is sold only between `available_from` and `available_until` | Buying a pack, checking the time server-side |

Rules that involve only the columns of one row are CHECK constraints in the schema, so the database enforces them: positive quantities, attack and defense of at least 1, two different players in a trade, battle, friendship or opponent list, a Shard transaction consistent with its reason, a trade closed only when it is no longer PENDING, the battle columns that depend on the mode and status, a single copy for Wanderers.
