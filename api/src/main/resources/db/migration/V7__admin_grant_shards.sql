-- ADMIN_GRANT records manual credits; ADMIN_REFILL maintains the testing balance floor for administrators.
ALTER TABLE shard_transaction DROP CONSTRAINT chk_shard_reason_consistent;

ALTER TABLE shard_transaction ADD CONSTRAINT chk_shard_reason_consistent CHECK (
  (reason = 'PACK_PURCHASE' AND pack_opening_id IS NOT NULL AND invited_player_id IS NULL
    AND season_id IS NULL AND orbit IS NULL AND amount < 0)
  OR (reason = 'INVITE_BONUS' AND invited_player_id IS NOT NULL AND pack_opening_id IS NULL
    AND season_id IS NULL AND orbit IS NULL AND amount > 0)
  OR (reason = 'SEASON_REWARD' AND season_id IS NOT NULL AND pack_opening_id IS NULL
    AND invited_player_id IS NULL AND orbit IS NULL AND amount > 0)
  OR (reason = 'ORBIT_REWARD' AND season_id IS NOT NULL AND orbit IS NOT NULL
    AND pack_opening_id IS NULL AND invited_player_id IS NULL AND amount > 0)
  OR (reason IN ('REGISTRATION_BONUS', 'DAILY_BONUS', 'COMEBACK_BONUS', 'EMAIL_BONUS',
    'ADMIN_GRANT', 'ADMIN_REFILL')
    AND pack_opening_id IS NULL AND invited_player_id IS NULL AND season_id IS NULL
    AND orbit IS NULL AND amount > 0)
);

ALTER TABLE shard_transaction DROP CONSTRAINT shard_transaction_reason_check;

ALTER TABLE shard_transaction ADD CONSTRAINT shard_transaction_reason_check CHECK (
  reason IN (
    'REGISTRATION_BONUS', 'DAILY_BONUS', 'COMEBACK_BONUS', 'EMAIL_BONUS',
    'SEASON_REWARD', 'ORBIT_REWARD', 'INVITE_BONUS', 'ADMIN_GRANT', 'ADMIN_REFILL', 'PACK_PURCHASE'
  )
);
