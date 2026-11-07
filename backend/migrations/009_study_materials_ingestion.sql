-- P-03: Study materials normalization and unique (user_id, lower(subject_tag), lower(title)) index for idempotent upserts.
UPDATE study_materials_registry
SET subject_tag = regexp_replace(BTRIM(subject_tag), '\s+', ' ', 'g'),
    title = regexp_replace(BTRIM(title), '\s+', ' ', 'g')
WHERE subject_tag <> regexp_replace(BTRIM(subject_tag), '\s+', ' ', 'g')
   OR title <> regexp_replace(BTRIM(title), '\s+', ' ', 'g');

DELETE FROM study_materials_registry a
USING study_materials_registry b
WHERE a.user_id = b.user_id
  AND LOWER(BTRIM(a.subject_tag)) = LOWER(BTRIM(b.subject_tag))
  AND LOWER(BTRIM(a.title)) = LOWER(BTRIM(b.title))
  AND (a.created_at < b.created_at OR (a.created_at = b.created_at AND a.id < b.id));

CREATE UNIQUE INDEX IF NOT EXISTS idx_study_materials_owner_subject_title_unique
ON study_materials_registry (user_id, LOWER(BTRIM(subject_tag)), LOWER(BTRIM(title)));
