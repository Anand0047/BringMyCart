ALTER TABLE saved_products
    ADD COLUMN product_category VARCHAR(32) NOT NULL DEFAULT 'OTHER',
    ADD COLUMN model_number VARCHAR(120),
    ADD COLUMN gtin VARCHAR(14);

-- Backfill only from provider-supplied category text; do not infer category from titles.
UPDATE saved_products
SET product_category = CASE
    WHEN lower(coalesce(product_categories::text, '')) ~ '(electronic|smartphone|mobile phone|laptop|computer|gadget|refrigerator|washing machine|air conditioner|television|microwave|appliance)' THEN 'ELECTRONICS'
    WHEN lower(coalesce(product_categories::text, '')) ~ '(footwear|shoe|sneaker|sandals|boots)' THEN 'FOOTWEAR'
    WHEN lower(coalesce(product_categories::text, '')) ~ '(beauty|cosmetic|skincare|personal care|makeup)' THEN 'BEAUTY_PERSONAL_CARE'
    WHEN lower(coalesce(product_categories::text, '')) ~ '(accessories|watch|jewellery|jewelry|wallet)' THEN 'ACCESSORIES'
    WHEN lower(coalesce(product_categories::text, '')) ~ '(fashion|clothing|apparel|shirt|dress|jeans)' THEN 'FASHION'
    WHEN lower(coalesce(product_categories::text, '')) ~ '(home|living|furniture|kitchen|decor|bedding)' THEN 'LIFESTYLE_HOME_LIVING'
    ELSE 'OTHER'
END;

UPDATE saved_products
SET availability = CASE
    WHEN lower(regexp_replace(coalesce(availability, ''), '[^a-z]', '', 'g'))
        ~ '^(outofstock|unavailable|notavailable|soldout)$' THEN 'OUT_OF_STOCK'
    WHEN lower(regexp_replace(coalesce(availability, ''), '[^a-z]', '', 'g'))
        ~ '^(instock|available)$' THEN 'IN_STOCK'
    ELSE 'UNKNOWN'
END;

ALTER TABLE saved_products
    ADD CONSTRAINT ck_saved_products_product_category CHECK (product_category IN (
        'ELECTRONICS', 'FASHION', 'FOOTWEAR', 'ACCESSORIES', 'BEAUTY_PERSONAL_CARE',
        'LIFESTYLE_HOME_LIVING', 'OTHER'
    )),
    ADD CONSTRAINT ck_saved_products_gtin CHECK (gtin IS NULL OR gtin ~ '^[0-9]{8,14}$');

CREATE INDEX idx_saved_products_user_category_created
    ON saved_products (user_id, product_category, created_at DESC, id DESC);
CREATE INDEX idx_saved_products_user_retailer_created
    ON saved_products (user_id, retailer, created_at DESC, id DESC);
CREATE INDEX idx_saved_products_user_availability_created
    ON saved_products (user_id, availability, created_at DESC, id DESC);
