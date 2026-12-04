-- V59 already adds the nullable VARCHAR(30) column. Preserve existing notes.
UPDATE public.products
SET unit = BTRIM(SUBSTRING(note FROM '^office-catalog-unit:(.+)$'))
WHERE (unit IS NULL OR BTRIM(unit) = '')
  AND note LIKE 'office-catalog-unit:%'
  AND CHAR_LENGTH(BTRIM(SUBSTRING(note FROM '^office-catalog-unit:(.+)$')))
      BETWEEN 1 AND 30;
