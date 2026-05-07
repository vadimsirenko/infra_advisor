-- Тэги: оставляем только code.
-- Раньше у тэга были name/description, но в UI и логике они не нужны.

ALTER TABLE tag
  DROP COLUMN IF EXISTS name;

ALTER TABLE tag
  DROP COLUMN IF EXISTS description;

