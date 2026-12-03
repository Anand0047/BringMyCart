-- Protect recognized legacy values immediately before the installed V10 SQL runs.
-- The V9 shape exists only after variants are added and before V10 adds product_category.
DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = current_schema() AND table_name = 'saved_products' AND column_name = 'variant_key'
    ) AND NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = current_schema() AND table_name = 'saved_products' AND column_name = 'product_category'
    ) THEN
        UPDATE saved_products
        SET availability = lower(availability)
        WHERE availability IS DISTINCT FROM lower(availability)
          AND regexp_replace(lower(availability), '[^a-z]', '', 'g')
              IN ('instock', 'available', 'outofstock', 'unavailable', 'notavailable', 'soldout');
    END IF;
END
$$;
