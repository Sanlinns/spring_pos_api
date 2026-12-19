# Thailand shop support

THAILAND maps to Asia/Bangkok and THB, symbol ฿, two decimal digits, BEFORE. MYANMAR remains the default. RegionCurrency remains authoritative.

Registration: POST /api/admin/shops/register using multipart fields username, email, password, role=ADMIN, shopId, shopCode=BKK001, shopName=Binhlaig Bangkok, address=Bangkok Thailand, businessType=MINI_SHOP, region=THAILAND, status=TRIAL, subscriptionPlan=TRIAL, subscriptionDays=14. Supply a password securely; do not commit it. Currency and timezone are derived on the server.

Admin and authentication responses add currencyCode, currencySymbol, currencyDecimalDigits and currencyPosition derived from region. Authentication also exposes timezone. Example owner/staff metadata: {"region":"THAILAND","timezone":"Asia/Bangkok","currencyCode":"THB","currencySymbol":"฿","currencyDecimalDigits":2,"currencyPosition":"BEFORE"}. Existing settings responses derive currency from region and ignore stale stored currency.

Frontend contract: use region, timezone, currencyCode, currencySymbol, currencyDecimalDigits, currencyPosition. Admin must offer THAILAND; Mini Shop must format THB with two decimals and use returned timezone for dates. No frontend changes are included. No additional environment variables are required.

Migration V80__support_thailand_shop_timezone.sql extends the timezone check without updating rows. V79 was already occupied by existing local face settings work.

Expected checkout arithmetic: 12.50 x 2 = 25.00, change from 100 = 75.00; 15.75 x 3 = 47.25, change from 50 = 2.75; 99.50 x 1 = 99.50, change from 100 = 0.50; combined cart = 71.75, change from 100 = 28.25. Existing checkout uses two-decimal HALF_UP rounding; this change does not alter it. Internal cost precision remains unchanged.

Limitations: full financial input validation, historical receipt currency snapshot behavior, authentication path coverage, and Bangkok report boundaries have not yet been fully verified. This is not a production readiness certification.

Windows verification: run .\mvnw.cmd clean test and .\mvnw.cmd clean package using Java 21 and disposable PostgreSQL only.

Ubuntu release procedure: back up the database using your established process; check out the reviewed commit; set JAVA_HOME to Java 21; run ./mvnw clean test and ./mvnw clean package against disposable test infrastructure; validate migrations against a staging copy; deploy the resulting target jar through the existing service configuration; restart the existing service and verify health and metadata. The actual service unit name must be obtained from the server before issuing restart commands. Do not change production credentials.

Docker: build through the repository's existing Docker configuration, validate against disposable PostgreSQL, then replace the backend container using the established deployment configuration. Do not recreate database volumes. Deployment has not been performed.

No exchange rates or currency conversion are introduced. Persisted timestamps and historical amounts are unchanged. Dashboard calculations should continue using ShopTime and inclusive start/exclusive end boundaries; Bangkok midnight is 17:00 UTC on the preceding UTC date.
