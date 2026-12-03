# Phase 6 — Product Intelligence & Live Price Comparison

## Scope and implementation status

This report covers Phase 6A through 6C on `feature/phase-6-product-intelligence`. Existing retailer saving, ownership, manual refresh, Axesso quota enforcement, and Scrape.do metadata enrichment were reused. No extension behavior, automatic refresh, price history, or scheduled job was added.

On-demand price comparison is **experimental**. Live cross-retailer accuracy verification and further matching work are deferred. API.SH remains unconfigured by default. Saved-product management and enrichment do not require API.SH.

## Implemented

- Deterministic category normalization; electrical appliances are classified as electronics before general home/lifestyle categories. Missing or ambiguous source taxonomy remains `OTHER`.
- V10 adds `product_category`, `model_number`, and `gtin`, with backfill, constraints, and listing indexes. V1–V9 are unchanged.
- Saved-product listing supports case-insensitive product-name search, retailer/category/price/availability filters, only `RECENT` or `OLDEST` sorting, user scoping, bounded page size, and deterministic ordering.
- Existing manual metadata refresh remains user-requested only and preserves cooldown, after-commit dispatch, provider routing, Axesso quota behavior, and old metadata on failed/partial refresh.
- `GET /api/v1/saved-products/{id}/price-comparison` verifies ownership before shared cache access. Category rules select Amazon and Flipkart by default, Croma for electronics, and Myntra for fashion/footwear/accessories/beauty/lifestyle. Provider calls are bounded and parallel, with partial results, timeouts, no retries, positive INR price checks, and validated product links.
- Exact cross-retailer matching requires the same GTIN or matching brand plus manufacturer model and agreement on known category-relevant variant/specification attributes. Titles and retailer-local IDs alone are not universal identifiers. Direct same-retailer lookup uses validated product identity and known variant checks. Myntra size comparisons require that exact size in detail data plus explicit availability.
- Caffeine cache has a 15-minute TTL, maximum 2,000 entries, in-flight deduplication, and normalized product/variant/India/currency/location identity. Ownership is checked before cache access. Cache is per process and transient failures are not retained as successful results.
- API.SH adapters implement documented GET search and product-detail routes for Amazon India, Flipkart, Myntra, and Croma. Search calls cost one application credit; detail calls cost three for Amazon and one for the other retailers. Known same-retailer product URLs/IDs bypass search. Search verification is limited to at most two candidates; there is no pagination, retry, or location-specific parameter.
- Amazon API.SH detail requests use `domain=in`; `price_value` is the comparable price, not list price. Valid ASINs are linked through canonical `https://www.amazon.in/dp/{ASIN}` URLs. Flipkart/Myntra/Croma use their documented selling-price fields rather than MRP/original price. Coupons, exchange bonuses, bank offers, and EMI discounts are not deducted.
- `APISH_API_KEY` is backend-only. The shared `RestClient` uses configurable base URL and timeouts, sends `x-api-key`, limits response bodies, and does not log credentials or raw bodies. Missing configuration prevents outbound requests.
- V11 adds persistent `api_sh_credit_usage`. Before each request, a PostgreSQL upsert atomically reserves the request cost against a default 900-credit application budget per UTC accounting month. Reservations are conservative and remain counted after failed calls. This app-level budget is separate from the provider's remaining credits and cannot guarantee no provider overage; configure an independent API.SH account/key cap.
- Provider failures and budget conditions are represented as per-retailer statuses (`NOT_CONFIGURED`, `CREDIT_BUDGET_EXHAUSTED`, `TEMPORARILY_UNAVAILABLE`, `UNABLE_TO_VERIFY_EXACT_MATCH`, `PRODUCT_NOT_FOUND`, `OUT_OF_STOCK`, `AVAILABLE`). A failed search is not presented as a definitive product-not-found result.

## API.SH request contracts reviewed

The documented base URL is `https://api.api.sh`, authentication is `x-api-key`, and requests use GET. Routes are `/amazon/v1/search`, `/amazon/v1/product`, `/flipkart/v1/search`, `/flipkart/v1/product`, `/myntra/v1/search`, `/myntra/v1/product`, `/croma/v1/search`, and `/croma/v1/product`. Search uses `q`. Detail uses the retailer's product URL or identifier; Amazon additionally targets India using `domain=in`. The request/response mappings were reviewed against API.SH documentation and the user-reported successful playground tests. This implementation did not make live API calls and did not use live credentials.

Official references: [Amazon search](https://api.sh/docs/amazon-search), [Amazon product](https://api.sh/docs/amazon-product), [Flipkart search](https://api.sh/docs/flipkart-search), [Flipkart product](https://api.sh/docs/flipkart-product), [Myntra search](https://api.sh/docs/myntra-search), [Myntra product](https://api.sh/docs/myntra-product), [Croma API](https://api.sh/croma-api), [errors](https://api.sh/docs/errors), and [pricing/credits](https://api.sh/pricing). Provider results do not guarantee sufficient identity or variant evidence; ambiguous candidates are rejected.

## Configuration

Set backend environment variables; do not place a key in frontend, extension, source control, or logs:

```text
APISH_API_KEY=<RapidAPI/API.SH key>
APISH_BASE_URL=https://api.api.sh
APISH_CONNECT_TIMEOUT=5s
APISH_READ_TIMEOUT=20s
APISH_MAX_CONCURRENT_REQUESTS=1
APISH_PERMIT_WAIT=45s
APISH_RETAILER_TIMEOUT=85s
APISH_OVERALL_TIMEOUT=90s
APISH_MONTHLY_BUDGET_CREDITS=900
APISH_MAX_CANDIDATES_TO_VERIFY=2
```

The application budget uses the first UTC day of each month. The exact account billing reset, balance, and provider-side cap are not inferred by the application. Configure a provider-side cap separately. Axesso remains in the saved-product metadata enrichment path; Scrape.do remains in existing metadata enrichment. API.SH is comparison-only and does not replace those providers.

## API surface

- `GET /api/v1/saved-products`: additive `search`, `retailer`, `category`, `minPrice`, `maxPrice`, `availability`, and `sort=RECENT|OLDEST` filters with server-side page/size.
- `GET /api/v1/saved-products/{id}/price-comparison?deliveryLocation=...`: authenticated and owner-scoped; selected comparison retailers are derived by backend category rules.
- Existing `POST /api/v1/saved-products/{id}/refresh` remains unchanged.
- API.SH is called only by the backend; no provider credential or direct provider API is exposed to clients.

## Verification

Frontend: current run passed 45 tests across 8 test files and the production build succeeded. Extension regression checks were rerun: 50 tests passed, TypeScript check passed, and production build succeeded; extension source was not changed for 6B.

Backend: before Phase 6B, the developer reported 99 tests (97 passed, 2 failed) and all ten Flyway migrations applied. The two reported failures concerned manufacturer identifier extraction and compatibility with a legacy Pageable `sort` parameter. Phase 6B adds mocked API.SH request/response, error, exact-match, and credit-budget tests; V11 has migration/concurrency coverage. In this workspace, Maven could not execute: the default `C:\.m2\repository` was inaccessible, and an alternate copied cache caused javac `AccessDeniedException` while resolving JARs. No 6B backend passing result is claimed. Tests are configured without a provider key and mock HTTP; no real API.SH credits were used. Run `cd backend && mvnw.cmd clean verify` in the normal Windows development environment.

Recommended frontend regression commands: `cd frontend && npm.cmd run test && npm.cmd run build`. Extension remains unchanged; check with its existing test/typecheck/build commands if desired.

## Known limitations and manual verification

- Real API.SH requests were not made in this implementation run. After configuring a key and independent provider cap, manually compare representative products with reliable GTIN/model/variant metadata. Confirm matching and rejected-variant cases, especially electronics storage/colour, clothing size, and product condition.
- Search result sparsity can lead to `UNABLE_TO_VERIFY_EXACT_MATCH` even when a similar listing exists; this is intentional. Missing requested Myntra size/availability evidence is not treated as an exact available match.
- The 900-credit app limit is atomic and persists through restarts, but cannot know external account consumption or enforce an external billing cap. Failed requests may still consume credits and are reserved conservatively.
- Caffeine is single-instance and clears on restart. No Redis, price history, or scheduled price refresh exists.
- API.SH response schemas can evolve; verify provider contracts before changing mappings. The current `APISH_API_KEY` was not supplied to tests or logged.

## Phase 6B verification follow-up (2026-11-24)

The developer-provided Surefire run had 116 tests with 4 failures and 2 errors. Inspection of the reports and source identified these causes:

1. **Credit reservation concurrency (implementation hardening):** the SQL conditional upsert was intended to be atomic, but the observed concurrent run accepted 20 requests against a 10-credit limit. Reservations now take a PostgreSQL transaction-scoped advisory lock keyed by UTC accounting month before the conditional upsert. The returned reserved total is checked before reporting success. This remains database-enforced across threads/instances; it is not JVM-only locking. Tests isolate the accounting-period row, assert both accepted 1-credit call count and persisted total, add concurrent mixed-cost reservations, and verify usage remains visible to a replacement budget client. V11 remains unchanged.
2. **Ownership/status test (test expectation):** the test profile intentionally sets the API.SH key to blank. The API.SH provider correctly reports `NOT_CONFIGURED`; its old `TEMPORARILY_UNAVAILABLE` expectation reflected the pre-6B Axesso comparison mock. A separate `PriceComparisonServiceTest` now verifies that a configured provider throwing a remote failure maps to `TEMPORARILY_UNAVAILABLE`. The integration test continues to assert that a different owner receives 404 before metadata work.
3. **Encoded search query assertions (test matcher):** Spring's mock request matcher compared raw percent-encoded query text. `%20` is valid wire encoding. Assertions now decode the raw query parameter before comparing the provider value, while a special-character regression asserts one encoding of spaces, ampersand, plus, and slash and rejects `%25` double-encoding sequences.
4. **Flipkart detail NPE (test setup plus defensive provider fix):** the known-product path intentionally requests the validated canonical Flipkart URL, but its mock was configured only for `id`, so Mockito returned null; the adapter then dereferenced the null response. The mock now matches the actual `url` contract. The adapter also treats null/empty product responses as `TEMPORARILY_UNAVAILABLE`, without returning a price, and has a regression test.
5. **AJIO comparison test (test scope):** AJIO is not an API.SH comparison retailer. Fashion categories select Myntra, not AJIO. The old test instantiated an unsupported AJIO adapter and failed as designed. It now models an AJIO-saved source product compared against a verified Myntra listing, ensuring the source colour/variant label is retained and checked without adding AJIO provider routing. Generic retailer-local `variant` attributes are excluded from cross-retailer attribute equality; the label and structured colour/size attributes remain exact-match checks.

The test profile sets `bmc.product-intelligence.api-sh.api-key` to an explicit blank value, so a developer's `APISH_API_KEY` environment variable does not enable live calls during tests. API client tests mock HTTP and budget tests use Testcontainers PostgreSQL.

**Post-fix verification is blocked in this Codex environment.** The focused Maven command could not run: the workspace Maven cache lacked the Spring Boot parent and network access was denied (`Permission denied: getsockopt`). Offline execution against the user's Maven cache compiled resources, then javac stopped with a JAR access error for `C:\Users\Anandh raj\.m2\repository\org\apache\logging\log4j\log4j-api\2.24.3\log4j-api-2.24.3.jar`. `mvnw.cmd clean verify` also cannot initialize its configured `C:\.m2\repository` here (`LocalRepositoryNotAccessibleException`). Therefore the fixes are not claimed as verified, and the prior 116-test failing run remains the latest executable backend result.

Run in normal Windows CMD with the configured Java 21 JDK:

```cmd
cd backend
mvnw.cmd -Dtest=SavedProductIntegrationTest,SavedProductMigrationIntegrationTest,ApiShClientTest,ApiShRetailerComparisonProviderTest,PriceComparisonServiceTest test
mvnw.cmd clean verify
```

No frontend or extension application code changed in this follow-up. Earlier frontend and extension results remain 45/45 and 50/50 respectively; no live API.SH request was made.

## API.SH client test follow-up (2026-11-24)

Two remaining `ApiShClientTest` failures were diagnosed and corrected:

- A literal plus sign was placed in the raw query. Spring encoded spaces and `&`, but a raw `+` is interpreted as a space by form-style query decoding. `ApiShClient` now builds each internal query value as a URI-template variable; this encodes a literal plus as `%2B` while preserving one-time encoding of spaces, ampersands, and slashes. The test still asserts the original decoded query and the raw single-encoded form.
- The four-retailer routing test registered the product expectation after making the search request. `MockRestServiceServer` rejects adding expectations once requests have begun. Both search and product expectations are now registered before either call executes; all four retailer route and credit-cost checks remain.

**Verification after these edits is blocked:** focused `ApiShClientTest` execution against the offline user Maven cache stopped during production compilation with javac access denied on `log4j-api-2.24.3.jar`. `mvnw.cmd clean verify` stopped before Maven lifecycle execution because configured repository `C:\.m2\repository` cannot be created. Thus the reported Windows result (122 tests, 1 failure, 1 error before this fix) remains the latest executable suite result; no post-fix pass is claimed. Run `cd backend && mvnw.cmd -Dtest=ApiShClientTest test` followed by `mvnw.cmd clean verify` in the normal Windows CMD environment. No live API.SH calls were made.

## Phase 6C investigation (2026-11-25)

Manual comparison returned Amazon TEMPORARILY_UNAVAILABLE and Flipkart/Croma PRODUCT_NOT_FOUND. The confirmed timeout mismatch was a five-second per-retailer limit versus the API.SH client's eight-second read timeout; its contribution to the observed failure requires provider response diagnostics. The prior cache excludes TEMPORARILY_UNAVAILABLE responses from completed-result caching; the fast repeated response remains unexplained without runtime evidence.

API.SH calls now share a process-local semaphore (default one permit, configurable with APISH_MAX_CONCURRENT_REQUESTS and APISH_PERMIT_WAIT); permits are obtained before reserving credits, bounded by a 15-second default wait and released in a finally block. Comparison limits are 35 seconds per provider and 40 seconds overall. Basic sanitized request/response, credit reservation, candidate count and cache hit/miss logs were added. A nonempty search with no shortlisted candidate now reports UNABLE_TO_VERIFY_EXACT_MATCH rather than definitive PRODUCT_NOT_FOUND. Dashboard list requests use a sequence guard so stale filter responses cannot replace newer results.

Frontend tests: 45 passed; production build passed. Backend verification was blocked before execution because Maven could not create C:\.m2\repository. No live API.SH calls were made. Concurrency, timeout, logging, category and cache regression coverage remains incomplete; the observed provider errors and category behavior require further investigation before Phase 6C is considered complete.

## Phase 6C response parsing follow-up

The developer verified 122 backend tests and 45 frontend tests before this change. The supplied Samsung comparison trace shows three HTTP 200 responses, 24 Flipkart candidates, zero shortlisted candidates and fresh outbound calls on repeat comparisons. It contains no product bodies. The following defects are reproducible from the adapters and published examples. The exact content of those three live responses remains unknown.

| Retailer | Contract checked and correction |
| --- | --- |
| Amazon India | Direct retrieval already sends the saved child ASIN in `url` with `domain=in`. API.SH documents a root product object with `asin`, `price_value` and nullable availability. Previously, unknown stock erased a valid quote. A verified price now retains its URL and UNKNOWN stock. Only confirmed in-stock INR quotes enter lowest-price selection. For the original child ASIN, unrelated saved specifications no longer have to be repeated. Conflicting identifiers or variant evidence still disqualify the quote. Parent ASINs and lists of available variants are never substitutes for the selected child. [Amazon product contract](https://api.sh/docs/amazon-product) |
| Flipkart | Search provides `products[]` with PID, title, brand and optional key specifications. It can omit the manufacturer model that detail verification needs. The previous shortlist required that model in the search row or its title. Discovery now ranks available evidence, rejects explicit conflicts, and verifies at most two candidates by PID. Detail checks still require cross-retailer identity and variant agreement. The search uses a short branded heading or model plus bounded structured attributes. The full saved attributes remain available for verification. [Search contract](https://api.sh/docs/flipkart-search), [product contract](https://api.sh/docs/flipkart-product) |
| Croma | The provider documents a root `products[]` with code, name and URL, plus count, total and pagination. The prior empty-array return preceded the candidate-count log. All recognized pages now log their count. A complete empty result can report PRODUCT_NOT_FOUND. Positive totals or another page preclude declaring an empty result definitive. Unknown structures are provider failures. Documented detail name/value specifications and selected `variant[]` are read separately from alternative offers. [Croma contract and example](https://api.sh/croma-api) |

Changes are confined to `ApiShClient.java`, `ApiShRetailerComparisonProvider.java`, `ExactProductMatcher.java`, `PriceComparisonService.java`, their affected tests (`ApiShClientTest.java`, `ApiShRetailerComparisonProviderTest.java`, `PriceComparisonServiceTest.java`) and this report. The semaphore, persistent credit counter, pricing cache and database schema retain their existing implementations.

Six new mocked regressions exercise a valid price with unknown stock, mismatched child ASIN, unrecognized product data, missing versus conflicting discovery evidence, the two-detail limit, compact queries, Croma empty/incomplete/unknown/populated responses, partial quotes and lowest-price eligibility. A concurrent client test also holds one retailer's request open, verifies another retailer times out without reserving credits, and reuses the permit after an HTTP 200 provider-error envelope. The tests use anonymized examples based on documented structures.

### Diagnosing the next manual comparison

Enable DEBUG for `com.bringmycart.bmc.productintelligence.comparison.ApiShRetailerComparisonProvider` locally. Compare the saved product once. Inspect the generated query, discovery counts, redacted candidate fields and rejection reasons, product parse shape, price presence, stock and final retailer statuses. HTTP 200 error envelopes, invalid JSON and oversized bodies have separate diagnostics. No raw response or header logging is needed.

If the observed result persists, supply the sanitized Amazon envelope shape and the fields `asin`, `domain`, `price_value`, currency and availability. For Flipkart supply the generated query, up to two shortlisted rows and their detail identifiers and selected attributes. For Croma supply count, total, next_page and one row if present. Omit headers, credentials, scripts, raw payloads and user information. Repeated cache misses with fresh requests are consistent with the existing exclusion of temporary failures.

### Verification of this change

The normal Windows wrapper command `mvnw.cmd clean verify` stopped before the lifecycle because Maven could not create `C:\.m2\repository`. A writable offline cache allowed Maven to resolve dependencies, but javac's ZIP filesystem hit a Windows `AccessDeniedException` while closing dependency JARs. For independent test evidence, all production and test sources were compiled with the locally cached Eclipse compiler and executed on Java 21 through Maven Surefire. All 33 comparison/client/product-intelligence tests passed. The full Surefire attempt reported 76 tests, zero assertion failures, seven errors and zero skips. All seven errors occurred during integration-class initialization because Testcontainers could not find a Docker environment. This is not a successful clean Maven verification. Run `cd backend` and `mvnw.cmd clean verify` with the normal development JDK and Docker to verify the full suite.

The frontend and extension were unaffected and were not rebuilt. No live comparison endpoint was called during verification.

## Phase 6C product identity normalization

Runtime evidence isolated the remaining identity defect after response parsing was corrected:

- Axesso's `manufacturer` field was persisted directly. Amazon storefront labels such as `Visit the Samsung Store` therefore became the comparison brand.
- Axesso model extraction used substring label matching. `Model Year = 2026` could be selected as a manufacturer model before a reliable `Item model number`.
- API.SH query generation preferred those two stored fields, producing `Visit the Samsung Store 2026`.
- The final same-retailer verification applied saved specifications after API.SH had already returned the same child ASIN. Missing optional specifications could therefore erase the verified Amazon quote.
- Structured Axesso specifications are stored as name/value arrays. The comparison loader previously read only object-shaped specifications, so legacy records lost RAM, storage and colour evidence before matching.

The correction introduces reusable identity normalization at metadata ingestion and comparison boundaries. Whole Amazon-style storefront wrappers and `Brand:` prefixes are removed while legitimate multiword brand names remain intact. Model-year-only values and measurement-like values are not manufacturer identifiers. Axesso model selection now requires an exact trusted label, ordered from `Item model number` through `MPN`, and no longer matches `Model Year`.

Existing saved products do not need to be deleted or enriched again. The comparison loader normalizes their stored brand and model in memory, reads both object and name/value-array specifications, and conservatively derives RAM, storage and colour from the product-title configuration. Stored display titles remain unchanged.

For the observed record, the comparison identity becomes:

| Field | Stored/runtime input | Comparison value |
| --- | --- | --- |
| Brand | `Visit the Samsung Store` | `Samsung` |
| Manufacturer model | `2026` | unknown |
| Commercial model | product title heading | `Galaxy S26 5G` |
| RAM | title/specification | `12GB` |
| Storage | title/specification | `256GB` |
| Colour | title/specification | `White` |
| Discovery query | previously `Visit the Samsung Store 2026` | `Samsung Galaxy S26 5G White 256GB` |

Discovery uses an exact commercial heading as evidence when a trustworthy manufacturer identifier is unavailable. Final cross-retailer acceptance remains strict. It requires a normalized matching brand, the same complete commercial model heading and equal relevant variant attributes. Explicit model, generation, RAM, storage, colour, size, capacity, condition and accessory conflicts are rejected. Search-title overlap alone cannot certify a result, and detail verification remains bounded.

For the original retailer, a validated matching child ASIN establishes product identity. A quote can retain a valid INR selling price and URL when universal identifiers, optional specifications or stock status are absent. Conflicting child ASINs and observed variant conflicts still reject it. UNKNOWN stock remains excluded from lowest-price selection.

New DEBUG diagnostics show sanitized raw and normalized identity fields, commercial-heading fallback, structured/title attribute provenance, generated query, discovery rejection reason and final same-retailer or cross-retailer verification reason. They do not log provider payloads or credentials.

Regression coverage includes storefront brand formats, `Brand:` prefixes, whitespace and case handling, multiword brands, missing brands, model-year rejection, exact model-label precedence, the observed Samsung title, query generation for phones, footwear and appliances, marketing-text removal, Amazon child-ASIN preservation, unknown stock, conflicting variants, normalized cross-retailer brands, accessory/model rejection and a fully mocked Samsung comparison flow. No live provider request is used.

### Product identity verification results

All 44 focused identity, comparison-provider, comparison-service, Axesso-mapper and HTML-extractor tests passed after the final changes. A wider Surefire run executed 82 tests. It had zero assertion failures, 75 passing tests and seven integration-class initialization errors because this environment could not access the Docker named pipe. The seven affected classes use Testcontainers. Maven's normal `clean verify` entry point remains blocked before compilation because its configured local repository is `C:\.m2\repository`, which this environment cannot create. Production and test sources were compiled using the locally cached compiler before the Surefire runs.

The latest developer-verified baseline remains 122/122 before these product-identity changes. Run `mvnw.cmd clean verify` in the normal Java 21 and Docker development environment for final regression verification. Frontend and extension sources were not changed by this correction and were not rerun. `git diff --check` passed with only the repository's existing line-ending notices.

The code-level root causes are confirmed. Live Amazon, Flipkart and Croma outcomes still require another manual comparison after restarting the backend. Passing mocked tests does not establish that the provider currently lists this unreleased or newly released product on every retailer.

## Phase 6C timeout and candidate optimization

The Samsung Galaxy S25 Edge trace confirmed that the earlier eight-second read timeout was reached by valid but slow API.SH detail calls. The client now defaults to a five-second connection timeout and a 20-second response timeout. Because all API.SH adapters share one fair process-local permit, comparison timing is now coordinated rather than configured as independent, conflicting limits: permit acquisition is bounded to 45 seconds, each retailer has an 85-second deadline, and the comparison has a finite 90-second overall deadline. All values are externally configurable through the variables listed above.

The absolute comparison deadline is passed into API.SH retailer operations. A queued request must retain enough time for one complete HTTP response before it may acquire the permit. The deadline is checked again after acquisition and before PostgreSQL credit reservation. Consequently, cancelled or expired queued work does not consume application credits or begin an outbound request. There are still no automatic retries. The permit remains released in a `finally` block after success, transport failure, body-read timeout, parse failure, or provider error. A real thread interruption preserves the interrupt flag; an ordinary socket read timeout no longer incorrectly marks the Java thread interrupted.

Failure diagnostics now preserve the processing stage (`permit_wait`, `transport`, `response_body`, `json_parse`, or provider classification), any HTTP status already received, elapsed time, sanitized exception type, root-cause type, and a bounded safe message. Thus an HTTP 200 followed by a body timeout retains status 200 instead of becoming an undifferentiated status-zero remote failure. URLs and configured API keys are redacted, and raw bodies and headers are never logged. The earlier live Flipkart `REMOTE_FAILURE` cannot be reproduced without a provider call, so its precise cause is not claimed; the next manual run will identify whether it occurs during body reading, JSON parsing, provider-envelope handling, or another request-processing stage.

Candidate discovery now derives a complete normalized commercial signature and rejects explicit model-family conflicts before spending a detail credit. For example, Galaxy S25 Edge conflicts with Galaxy S25, S25 Ultra, Z Fold7, and Z Fold8; harmless formatting differences remain acceptable discovery evidence. This is generic token normalization, not a Samsung allowlist. Search candidates may still omit manufacturer model numbers, but missing evidence does not become a conflict; final detail verification remains strict.

Conservative title parsing now distinguishes RAM from unlabelled storage in structured title segments and retains multiword manufacturer colours such as Titanium Silver, Titanium Whitesilver, Silver Shadow, and Black Titanium. Screen size, battery capacity, and camera resolution are not treated as memory. Query terms retain their meaningful title order, compact storage units (`256GB`), and remove generic discovery words such as `AI` and `Smartphone`. The observed query becomes `Samsung Galaxy S25 Edge 5G Titanium Silver 256GB`. The maximum two detail requests per retailer remains a ceiling; candidates rejected for accessory, brand, commercial-model, or known variant conflicts cause no detail call.

### Timeout optimization verification

- Focused mocked verification: 48 tests passed, zero failures/errors/skips (`ApiShClientTest`, `ComparisonIdentityTest`, `ApiShRetailerComparisonProviderTest`, `PriceComparisonServiceTest`, and `ProductIntelligenceTest`). Coverage includes configurable defaults, connection and post-HTTP-200 body timeouts, observed-status preservation, permit reuse, interruption, bounded waiting, expired work consuming no credit, the finite overall deadline, successful partial results, commercial-model conflicts, title variants, bounded detail calls, and the normalized S25 Edge query.
- Wider Surefire run: 91 tests executed; 84 passed, zero assertion failures, and seven integration-class initialization errors. All seven errors were caused by Testcontainers being denied access to `\\.\pipe\docker_engine`; no test reached its application assertions in those classes.
- Production and test sources compiled successfully with the locally cached Eclipse compiler on Java 21. The standard `mvnw.cmd clean verify` could not complete here because javac encountered access denied on a dependency JAR in the writable Maven cache. This is not a successful full Maven verification.
- `git diff --check` is required after the documentation update. Frontend and extension code were not changed and were not rerun. No live API.SH request was made.

Manual verification remains necessary after restarting the backend. Confirm that a slow Amazon detail call can complete within the configured read timeout, inspect the new staged Flipkart failure diagnostic if it still fails, and verify that incompatible Croma models no longer reserve detail credits. Passing mocked tests does not prove current provider latency or catalog availability.

## Phase 6C category and cross-retailer identity correction

The iPhone runtime trace exposed three separate identity defects rather than an API transport problem:

- Category persistence previously normalized only a nonempty provider category list. An Axesso response without usable categories left a new smartphone as `OTHER`, and comparison routing trusted that persisted value indefinitely. Enrichment now resolves a category from structured categories first and a conservative product-type title fallback second. A comparison of a legacy `OTHER` record performs the same local normalization and persists only a more specific category; it does not call an external provider or overwrite an existing non-`OTHER` classification. Ambiguous structured labels such as `Mobiles & Accessories` use the product title to distinguish a phone from a phone accessory.
- Commercial-heading extraction required the saved title to begin with the separately supplied brand. Consequently, `iPhone 18 Pro (256 GB) - Silver` with structured brand `Apple` had no commercial identity or product type. The extractor now accepts a meaningful brand-independent model heading, strips configuration punctuation, and separately derives storage and colour. It produces `Apple iPhone 18 Pro Silver 256GB` and routes the product to Amazon, Flipkart, and Croma.
- API.SH detail mapping treated generic retailer fields such as `model` and `article_number` as universal manufacturer model numbers. A retailer-local identifier could therefore cause a false `conflicting_model` result. Cross-retailer manufacturer-model checks now use only fields with manufacturer semantics (`manufacturer_model_number`, `manufacturer_model`, `model_number`, `model_no`, or `mpn`). Fashion/footwear style codes remain category-specific identity evidence. Harmless identifier punctuation is normalized; genuinely different trusted identifiers still reject the candidate. The redacted live identifiers were not supplied, so the actual live conflict cannot be declared genuine or false until the next diagnostic run.

Candidate discovery now compares conservative product types and complete commercial headings before spending a detail credit. A smartphone and tablet, phone and accessory, laptop and bag, headphones and replacement parts, appliance and cover, or footwear and shoe accessory are rejected when the conflict is explicit. Missing product-type evidence remains unknown rather than a mismatch. This prevents the observed iPad candidate from reaching Flipkart product details while retaining bounded verification for plausible incomplete rows.

Search-query normalization now deduplicates equivalent capacity forms (`256 GB` and `256GB`, `1 TB` and `1TB`) without merging RAM and storage. Leading/trailing colour separators are removed, so `- Silver` becomes `Silver`; meaningful multiword manufacturer colours remain distinct. Search queries remain discovery inputs only and do not relax final exact-product or variant verification.

Same-retailer Amazon child-ASIN verification remains authoritative for a saved Amazon listing. Cross-retailer acceptance still requires compatible normalized brand and commercial identity, exact known variants, and no trusted manufacturer-identifier conflict. A provider-verified commercial match is no longer discarded solely because the candidate omitted a manufacturer model number, but a genuine trusted conflict cannot be bypassed. Sanitized DEBUG diagnostics now report commercial models, product types, identifier provenance/reliability, non-reversible identifier fingerprints, attribute conflicts, and the final rejection reason without logging raw provider responses or credentials.

### Regression verification

- Focused category, identity, API.SH adapter, and comparison-service suite: 41 tests passed, zero failures/errors/skips.
- Enrichment state, recovery, fallback, listener, and Axesso provider suite: 16 tests passed, zero failures/errors/skips.
- Wider Surefire execution: 99 tests discovered; 92 passed with zero assertion failures, and seven Testcontainers integration classes failed during initialization because this environment was denied access to `\\.\pipe\docker_engine`. Those classes did not reach application assertions.
- All production and test sources compiled successfully with the locally cached Eclipse compiler on Java 21. The standard Maven `clean verify` path remains unavailable in this workspace because its configured Maven repository/JAR access is restricted; this is not a successful full Maven verification.
- Frontend and extension sources were not changed by this correction, so their suites were not rerun. No live API.SH request was made.

Run `cd backend && mvnw.cmd clean verify` in the normal Java 21/Docker environment. Then restart the backend and repeat the authorized iPhone comparison. Confirm `category=ELECTRONICS`, retailers `[AMAZON, FLIPKART, CROMA]`, query `Apple iPhone 18 Pro Silver 256GB`, no iPad detail request, and inspect the trusted manufacturer-identifier fingerprints/provenance if Flipkart still reports `conflicting_model`. Passing mocked tests does not establish live cross-retailer catalog compatibility.

### Targeted manufacturer-identifier regression

Matching manufacturer fingerprints reached `ExactProductMatcher.verifyRequiredAttributes`. Its second map pass rejected provider-only attributes as `missing_source_condition` or `missing_source_ram`, even after all shared values agreed. This change addresses FR-012 and uses explicit manufacturer part-number evidence from saved specifications and retailer detail. The exception is limited to smartphones with equal part numbers, matching manufacturer and commercial identity, and independently matching storage and colour. The candidate also needs credible new-condition evidence from its condition field or an explicit listing description such as factory sealed. A non-new conflict or explicit RAM, storage, colour, model, or part-number disagreement still rejects the quote. Generic model equality and retailer-local identifiers retain the strict attribute check.

The S25 Edge commercial heading now drops the generic suffix `AI Smartphone` and retains `Edge 5G`. Discovery still uses `Samsung Galaxy S25 Edge 5G Titanium Silver 256GB`. Fixtures cover the two one-sided attributes, condition ambiguity, identifier and variant conflicts, three-retailer iPhone results, Samsung Amazon/Croma matching, and lowest-price eligibility. The API.SH adapter and final service already share the matcher.

The comparison timestamp comes from the provider response when a valid observation timestamp is supplied. Application retrieval time is the fallback when the response supplies no valid timestamp. Saved-product refresh time is independent. An older provider timestamp can therefore survive a fresh request on a cache miss. No defect was established from the supplied runtime evidence and the mapping was left intact. A mocked regression asserts that an older provider timestamp is preserved.

Changed `ExactProductMatcher.java`, `ComparisonIdentity.java`, `ApiShRetailerComparisonProvider.java`, and `ComparisonIdentityTest.java`. The focused Maven invocation exited before compilation because it could not create `C:\.m2\repository`. No tests ran in this increment. Full verification shares that blocker. No live calls were made. During manual verification, check whether saved specifications and both retailer details explicitly supply compatible part numbers and new-condition evidence. Matching generic fingerprints alone cannot establish that scope. Compare both phones and verify the second Flipkart identifier remains rejected.

### Phase 6 closure and availability migration

A read-only Flyway history query confirmed that persistent `bringmycart_dev` has successfully applied V10 and V11. Both files retain their original contents and checksums. V10 strips uppercase characters before converting the remaining text to lowercase, so legacy values such as `In Stock` and `OUT_OF_STOCK` could become `UNKNOWN`.

For older databases, the Flyway `beforeEachMigrate.sql` callback lowercases recognized availability values when the saved-products schema has the V9 variant column and lacks the V10 category column. The original V10 then converts them to their canonical values. For databases already at V10 or V11, V12 normalizes only surviving values whose meaning is known. A value already reduced to `UNKNOWN` carries no evidence of its previous stock status and is left unchanged. No existing database was migrated or manually updated during this work.

The migration suite covers populated V9-to-V12 and V11-to-V12 upgrades in isolated schemas within its disposable PostgreSQL container. The first verifies title-case, uppercase, lowercase, null and unknown stock values. Both compare saved-product snapshots for unrelated metadata and ownership fields.

- PostgreSQL executed the callback, unchanged V10, and V12 SQL successfully on session-local temporary fixtures. All eight availability cases and the unchanged title assertion passed. The transaction was rolled back. This verifies SQL behavior independently of Flyway callback discovery.
- Standard Maven `verify` with the workspace-local repository reached test compilation, then hit the cached `hamcrest-3.0.jar` compiler error. The cached Eclipse compiler compiled the test sources. Offline Surefire passed all 49 focused comparison tests. The broad Surefire run passed 113 tests with zero assertion failures and zero skips. Seven integration classes failed at startup because Testcontainers could not access the Docker named pipe, so the Flyway integration assertions remain pending.
- Frontend: 45 tests passed and production build passed. Extension: 50 tests passed and production build passed. No provider requests were made.

Merge readiness requires a green standard Maven run in a Docker-enabled shell, including both new migration integration cases. Experimental comparison accuracy is outside this acceptance gate.
