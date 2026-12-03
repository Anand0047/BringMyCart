-- Only canonicalize values that still contain reliable stock evidence.
-- V10 already replaced some legacy inputs with UNKNOWN. Their originals cannot be inferred.
UPDATE saved_products
SET availability = CASE
    WHEN regexp_replace(lower(availability), '[^a-z]', '', 'g') IN ('instock', 'available')
        THEN 'IN_STOCK'
    ELSE 'OUT_OF_STOCK'
END
WHERE availability IS DISTINCT FROM 'IN_STOCK'
  AND availability IS DISTINCT FROM 'OUT_OF_STOCK'
  AND regexp_replace(lower(availability), '[^a-z]', '', 'g')
      IN ('instock', 'available', 'outofstock', 'unavailable', 'notavailable', 'soldout');
