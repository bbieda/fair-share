-- Repayments confirmed by the other side, and profile photos on the server (docs/chmura.md).
-- Run once, BEFORE uploading the api.php that reads the new columns:
--   ssh ad-fs mysql < server/migrations/003_settlements_photos.sql
ALTER TABLE fs_expenses ADD COLUMN awaiting_id CHAR(36) NULL AFTER is_settlement;
ALTER TABLE fs_persons ADD COLUMN photo_id CHAR(36) NULL AFTER default_currency;
CREATE TABLE fs_photos (
    person_id CHAR(36) NOT NULL PRIMARY KEY,
    photo_id CHAR(36) NOT NULL,
    data MEDIUMBLOB NOT NULL,
    created_at BIGINT NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
