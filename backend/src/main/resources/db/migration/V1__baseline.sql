-- Baseline. Real tables arrive in Week 2 (organizations, stores, users).
-- citext gives case-insensitive emails and SKUs without lower() everywhere.
CREATE EXTENSION IF NOT EXISTS citext;
