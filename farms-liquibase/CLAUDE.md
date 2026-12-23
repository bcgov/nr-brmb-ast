# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

`farms-liquibase` holds the PostgreSQL schema, tables, views, and PL/pgSQL functions/procedures for BC Gov's FARMS program (see `../farms-legacy/CLAUDE.md` and `../farms-api/CLAUDE.md`), plus the Liquibase changesets that apply them. It's a Postgres port of a legacy Oracle schema — the `farms_<name>_pkg` naming throughout is a holdover from Oracle packages, each translated into its own Postgres schema. It is one component of the larger `nr-brmb-ast` monorepo (siblings: `farms-api`, `farms-legacy`, `openshift`, `crunchy-postgres`).

There is no local build/test tooling — this repo's only "build" is packaging SQL files into a Liquibase Docker image; correctness is verified by running `liquibase update` against a real Postgres instance.

## Directory structure — read this before editing

- **`database/`** — the single source of truth for the *current* definition of every DB object, one `.sql` file per object, organized by schema:
  - **`database/farms/`** — the main data schema: `tables/`, `views/`, `constraints/` (FK/check constraints, one file per table, applied separately from the table's own `CREATE TABLE`).
  - **`database/farms_<name>_pkg/`** — one Postgres schema per legacy Oracle package (`farms_import_pkg`, `farms_calculator_pkg`, `farms_enrolment_read_pkg`, etc.), each with `schema.sql` (the `CREATE SCHEMA ... AUTHORIZATION "app_farms"`), `grants.sql` (all `GRANT EXECUTE ... TO "app_farms_rest_proxy"` for that schema's routines), and `functions/`/`procedures/` subfolders, one file per routine.
  - **`database/roles/`** — role DDL (e.g. `proxy_farms_rest.sql`, the login role the REST API connects as; password comes in as a `${POSTGRES_PROXY_USER_PASSWORD}` placeholder substituted by env/Vault, not a literal).
- **`releases/01_00_xx/01_00_00/00/`** — the **only** release currently wired into `changelog.json`. Its per-schema `.json` files (`00_schema.json`, `01_functions.json`, `02_procedures.json`, `03_grants.json`) are Liquibase changesets whose `sqlFile.path` entries point *back* at files under `database/` via relative paths (e.g. `../../../../../database/farms_import_pkg/functions/append_imp.sql`) — they don't embed or duplicate SQL. `changelog.json` → `release.json` → per-package `includeAll`.
- **`db_preconditions/`** — one-off manual bootstrap SQL (create database, create login, create roles, create schema, create extensions) run by hand via `psql` before Liquibase ever runs against a fresh environment — see `README.md` for the exact walkthrough (including the `ora2pg` Oracle→Postgres data migration steps).
- **`scripts/`** — **legacy/dead**, superseded by the `database/`+`releases/` split in PR #85 (`Feature/as 3510 reorganize database scripts for liquibase`). Not copied into the Docker image (see `Dockerfile`) and not referenced by any changelog. Don't add new files here.

### How routine changes get deployed

Liquibase is working and in sync with **farmsprod**, so changes to farmsprod are applied with Liquibase. No changeset uses `runOnChange`, and a changeset that has already run is never re-run, so an in-place edit to a file under `database/` is **not** picked up by `liquibase update` on its own. For a routine/table change:

1. Edit the file in `database/` in place; it stays the single source of truth for the current definition. The checksum of an `sqlFile` change covers the file's content, so this changes the checksum of the already-applied `releases/01_00_xx/01_00_00/00/` changeset that points at the file, and Liquibase validates checksums before every `update`. Give that old changeset `"validCheckSum": "ANY"` (already done for `farms_import_pkg/functions`, `farms_import_pkg/procedures`, `farms_version_pkg/procedures` and `farms_webapp_pkg/procedures`) or `update` fails on farmsprod. This is safe only for changesets that contain nothing but `CREATE OR REPLACE` routines (or compatible views).
2. Add a **new changeset** under `releases/01_00_xx/01_00_01/00/` (or the current release folder) that applies the change, and include it from `changelog.json`. Either an SQL-formatted file with the SQL in it, or a JSON changeset whose `sqlFile.path` points back at the changed `database/` files (see `import_timestamps.json`, which re-applies seven routines this way). Re-applying `CREATE OR REPLACE` is harmless. A brand-new object also needs its `sqlFile` entry in the relevant package's `.json`.

**dev, dlvr and test are the exception, temporarily.** Liquibase cannot run there (dev has old history, test has checksum mismatches). Until those environments are cleaned up, apply each change to them by hand: run the file's `CREATE OR REPLACE` / DDL directly against that database. Test changes in dev first, then promote through Liquibase to farmsprod.


### Tables, constraints, indexes and data are different

Only routines (and compatible views) are safe to re-apply, because `CREATE OR REPLACE` is idempotent. Do not re-point a new changeset at a table, constraint, index or data file.

- **Most tables were created by `ora2pg`, not Liquibase.** The roughly 130 files in `database/farms/tables/` describe the end state of those tables, and no changeset points at them (the one exception is `farm_urls.sql`, which Liquibase created). Editing one has no effect on any database and cannot break a checksum.
- **A schema change to a table is a new, idempotent `ALTER TABLE` changeset** (`ADD COLUMN IF NOT EXISTS`, `DROP COLUMN IF EXISTS`, and so on) in the current release folder, like `01_00_01/00/schema_drift_fixes.sql`. Update the matching `database/farms/tables/` file to the new end state as well.
- **`releases/01_00_xx/01_00_00/00/farms/ddl/tables/*.sql` are one-off table rebuilds, not routines.** Each of `farm_benchmark_per_units`, `farm_fair_market_values`, `farm_inventory_item_details`, `farm_zbpu_benchmark_per_units`, `farm_zfmv_fair_market_values` and `farm_zivpr_iv_premium_rates` was an `ora2pg` table. The script creates a `_new` table with `url_id` or `file_location` at the right column position, copies the rows, drops the original and renames. Never edit or re-run these. A rebuild like that is the only way to put a column somewhere other than the end.
- **Constraints, indexes and DML** are not idempotent either. Always add a new changeset; data fixes are one-off.

## Deployment pipeline

- **`Dockerfile`** — `FROM liquibase/liquibase:4.30.0`, copies in only `database/`, `releases/`, `changelog.json`, `liquibase.properties`. `liquibase.properties` sets `driver: org.postgresql.Driver` and `schema: farms`; the JDBC URL/credentials are supplied at runtime via `LIQUIBASE_COMMAND_URL`/`LIQUIBASE_COMMAND_USERNAME`/`LIQUIBASE_COMMAND_PASSWORD` env vars, not baked into the image.
- **CI** (`../.github/workflows/liquibase-ddl.yml`) — manually dispatched (`workflow_dispatch`, choose `ENVIRONMENT_NAME`/`NAMESPACE`/`TAG`). Builds and pushes `ghcr.io/bcgov/farms-liquibase`, then calls `openshift-deploy.yml` with `MICROSERVICE_NAME: farms-liquibase`.
- **Actual migration run** — `../openshift/farms-liquibase-job.yaml`, a Kubernetes `Job` (not covered by `openshift-deploy.yml`'s normal flow — see `../openshift/CLAUDE.md`) that runs `liquibase update --changelog-file=#{CHANGELOG_FILE}#` after sourcing DB credentials injected by HashiCorp Vault into `/vault/secrets/env`.
- To stand up a brand-new environment from scratch, follow `README.md` end-to-end: manually run the `db_preconditions/` SQL via `psql` against the Crunchy Postgres cluster, optionally migrate data from Oracle via `ora2pg`, then trigger the *Liquibase DDL application* GitHub Action to apply `database/`/`releases/`.

## Conventions

- All identifiers are lowercase `snake_case`, often abbreviated to fit Oracle's legacy 30-character identifier limit (e.g. `pi_deemed_bnft_manual_calc_ind`, `farm_zbpu_benchmark_per_units`) — match existing abbreviation style rather than using full words when adding columns/objects to an existing table family.
- Object ownership/grants follow a fixed two-role model throughout `database/`: `app_farms` owns every schema/object; `app_farms_rest_proxy` gets `USAGE` on the schema plus `EXECUTE` on every function/procedure (read/write split further by which `_read_pkg`/`_write_pkg` schema a routine lives in). When adding a new routine, add a matching `GRANT EXECUTE ... TO "app_farms_rest_proxy"` line to that schema's `grants.sql`.
- Table-level FK/check constraints live separately from the table DDL, under `database/farms/constraints/<table_name>.sql`, one file per table — add new constraints there, not inline in the `tables/` file.
