-- Product categories of receipt items (docs/ai.md), for a database created from schema.sql before 2026-12.
-- Run once, BEFORE uploading the api.php that writes the column:
--   ssh ad-fs mysql < server/migrations/002_item_categories.sql
ALTER TABLE fs_expense_items ADD COLUMN category VARCHAR(40) NULL AFTER position;
