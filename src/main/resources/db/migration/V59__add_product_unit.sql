ALTER TABLE public.products
    ADD COLUMN unit VARCHAR(30);

UPDATE public.products
SET unit = BTRIM(SUBSTRING(note FROM '^office-catalog-unit:(.+)$'))
WHERE unit IS NULL
  AND note LIKE 'office-catalog-unit:%'
  AND CHAR_LENGTH(BTRIM(SUBSTRING(note FROM '^office-catalog-unit:(.+)$')))
    BETWEEN 1 AND 30;