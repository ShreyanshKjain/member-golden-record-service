# member-golden-record-service

[![tests](https://github.com/ShreyanshKjain/member-golden-record-service/actions/workflows/tests.yml/badge.svg)](https://github.com/ShreyanshKjain/member-golden-record-service/actions/workflows/tests.yml)

A backend service for Oak Meridian outreach data. It ingests the member export pages and the claims feed,
merges them into one golden record per member, and serves a member lookup, a care-manager filter and a
prioritised outreach list per care manager. A replay of any file changes nothing.

- Deployed: https://member-golden-record-service.onrender.com
- Health: [/health](https://member-golden-record-service.onrender.com/health),
  readiness: [/ready](https://member-golden-record-service.onrender.com/ready)
  (the same as `/actuator/health/liveness` and `/actuator/health/readiness`)
- Status view (ingest runs and counts): [/admin/status](https://member-golden-record-service.onrender.com/admin/status)
- Metrics: [/metrics](https://member-golden-record-service.onrender.com/metrics) (the same as `/actuator/prometheus`)

Stack: Java 25, Spring Boot 4, PostgreSQL 17, Flyway, plain SQL through `JdbcTemplate`. Host: Render (Docker).

## Try the deployed service

The member API needs a JWT in the `Authorization` header. These two demo tokens are valid for 30 days from
2026-12-30. They guard synthetic data only. A real deployment would never publish a token.

```bash
BASE=https://member-golden-record-service.onrender.com
# Tenant oak-meridian, which owns the export files:
TOKEN=eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJkZW1vLWlzc3VlciIsImF1ZCI6Im1lbWJlci1nb2xkZW4tcmVjb3JkLXNlcnZpY2UiLCJzdWIiOiJkZW1vLWNsaWVudC1vYWstbWVyaWRpYW4iLCJ0ZW5hbnQiOiJvYWstbWVyaWRpYW4iLCJpYXQiOjE3OTg2NDgxMDAsImV4cCI6MTgwMTI0MDEwMH0.gUGlhZJUMaxJBmz8FD9JMHzLdqEiDF1MzS0YDqQM92YZVqCxCef14q3KK11WeCWAVkp1Glhx2-bAsTU857EbChSZ0EfqLAJdGFqrB07eW2t8r_dDSjW8i5xh8VISgoWTl1JFpRu4H0NX0suVfoAH_Nn7E9ODXq0CfGW8jbdhtf9MU5ko6zuEvInPcGKKNpQhovx7YyfBxtgpw69wnMBc4Dswr3F1k3pFtSKhId4dPI50etnYyh5UNB6axNJeCh8b0AXLG_2zxunfMqFwA_KbnB-89XWkxk6ZN9jv8t0Xv80rcq9MZrbe0NiaOFe4obeTmSW49xFQQx4XQpRIz516Mw
# Tenant pine-valley, which has no data. It shows tenant isolation:
OTHER=eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJkZW1vLWlzc3VlciIsImF1ZCI6Im1lbWJlci1nb2xkZW4tcmVjb3JkLXNlcnZpY2UiLCJzdWIiOiJkZW1vLWNsaWVudC1waW5lLXZhbGxleSIsInRlbmFudCI6InBpbmUtdmFsbGV5IiwiaWF0IjoxNzk4NjQ4MTAwLCJleHAiOjE4MDEyNDAxMDB9.mVSWi02mZvcXKt1QqTbsiouWnNPeURnDNjb-jcwzSy2RGF4UO9TYgGjqra1TB1YhsqFoh9au1eFZs11MrfIsD5wkYnEDrRdTezHBRkL8H4d6YboHkFGYO2KCf1bJC_mgvUGgelWzEBQo8RyCMfQ0xomUD7ZCF0RtIWlH8Y6vrGBEIo5vTHhzIOhfVJdzxzpG8VWyGPbqbbOCc-jJ4at9XVkfTJZL1hKJmjrEdC4ZKFkASpph1UbKyJtetrmWVN4ZAAW404vhNRdu_ZuteyO4MMgtY6lYDWQb5hH6BsUOGWQtg2IfaZ-cGImNEWJPxSvUCD-LxLwboXbvNmnTYtEUuw

curl -s -H "Authorization: Bearer $TOKEN" $BASE/v1/members/SYN-M-455594          # lookup by ID (the second key of a merged pair finds its golden record)
curl -s -H "Authorization: Bearer $TOKEN" -G $BASE/v1/members --data-urlencode "care_manager=Alvarez R."
curl -s -H "Authorization: Bearer $TOKEN" -G $BASE/v1/outreach-list --data-urlencode "care_manager=Alvarez R." --data-urlencode "limit=5"
curl -s -H "Authorization: Bearer $TOKEN" $BASE/v1/care-managers
curl -s -X POST -H "Authorization: Bearer $TOKEN" $BASE/v1/ingest/replay         # replays the four files: every row comes back unchanged
curl -s -o /dev/null -w '%{http_code}\n' -H "Authorization: Bearer $OTHER" $BASE/v1/members/SYN-M-455594   # 404: another tenant sees nothing
curl -s -o /dev/null -w '%{http_code}\n' $BASE/v1/care-managers                  # 401: no token
```

## Run it locally

```bash
docker compose up --build                            # Postgres 17 plus the service on http://localhost:8080
./mvnw test                                          # 46 tests that need no database
SPRING_DATASOURCE_PASSWORD=<password> ./mvnw test    # plus 10 tests against a PostgreSQL on localhost:5432
```

The test workflow runs all 56 tests on every push, with a PostgreSQL service. The ten database tests check
that a replay changes nothing, that a newer export replaces an older one and an older one never overwrites a
newer one, that the same holds for two versions of a claim, that a tie on the event date never drops an opt-out,
that a replay adds no second dead letter, that a member with two care managers is found under each of them,
that a broken file fails its run and changes nothing, and that one tenant's ingest touches no other tenant.

The service loads the bundled export files (`src/main/resources/exports`) at every start. So every start is
also a replay, and `/admin/status` shows it as runs with zero changes.

## API

| Call | What it returns |
|---|---|
| `GET /v1/members/{member_key}` | The golden record. Any source `member_key` of a merged person finds it |
| `GET /v1/members?care_manager=` | Every golden record of that care manager, listed or not, with the reason when it is off the list. A member with a care-manager conflict shows under each of its care managers |
| `GET /v1/outreach-list?care_manager=&limit=` | The members that may be contacted, in priority order, with their rank. `limit` must be 1 or more |
| `GET /v1/care-managers` | The care managers of the tenant, with member counts |
| `POST /v1/ingest/replay` | Replays the bundled files and returns the counts of each run. One replay runs at a time; a second call gets 409 |
| `GET /admin/status` | Open. Ingest runs and counts of one tenant. Numbers only, no member data. Without a token it shows the demo tenant; with a token it shows the token's tenant |
| `GET /health`, `GET /ready` | Open. Readiness also checks the database |
| `GET /metrics` | Open. Includes `golden_ingest_rows_total{result=...}` and `golden_ingest_last_success_epoch_seconds` (lag is now minus this value) |

## Where to look in the code

| File | What it holds |
|---|---|
| `domain/MergeRules.java` | How source rows and claims become one golden record: the merge key, consent, status, care manager, gaps |
| `domain/OutreachOrder.java` | The order of an outreach list |
| `domain/Normalizer.java` | The opt-out codings and the match key |
| `ingest/IngestService.java` | The upserts, the newest-event-date rule, the golden rebuild and the run counts |
| `ingest/ExportParser.java` | File validation and rejected rows |
| `api/MemberController.java` | The lookup, the care-manager filter and the outreach list |
| `api/Tenant.java`, `config/SecurityConfig.java` | The tenant from the JWT, and which paths are open |
| `db/migration/V1__init.sql` | The tables |
| `src/test` | `MergeRulesTest`, `OutreachOrderTest`, `NormalizerTest`, `ClaimTest`, `SourceMemberTest`, `TenantTest`, `BundledFilesTest` (the real files), `ReplayIntegrationTest` (PostgreSQL) |

## How a replay stays safe

1. A source row is keyed by `(tenant_id, member_key)`. The newest event date wins, so an older file never overwrites a
   newer one. For a member row the event date is the file's `snapshot_date`. For a claim it is `service_date`,
   and a claim is keyed by `(tenant_id, member_key, code, service_date)`. Of two versions of one claim, the one
   with the later `received_date` wins.
2. Two different member rows with the same key and the same event date are settled by their content, not by
   arrival order. The row that keeps the member off the lists wins, so a tie never drops an opt-out. If both rows
   agree on that, the higher content hash wins.
3. Golden records are recomputed from the stored source rows by pure code (`MergeRules`), and a golden record is
   rewritten only when its content hash changed. A replay therefore reports `rows_unchanged` and `golden_updated = 0`.
4. One ingest runs at a time per tenant (a Postgres advisory lock), inside one transaction.
5. A dead letter is stored once per file content and row number, so a replay adds none.

## Rules applied from the kickoff

| Topic | Rule in the code |
|---|---|
| Consent | An opt-out in any source row wins, with no exceptions. Lists are read from the current golden records, so an opt-out takes effect on the next call |
| Eligibility | Only `active` members are on a list. The status check runs first, so a deceased member can never reach a list |
| Prioritisation | Most open gaps first, then `member_key`. A claim that closes a gap removes it first |
| Data quirks | One person under two keys is merged. Phone alone never merges. Opt-out has seven codings and they are mapped in one place |
| Privacy | Logs, URLs and query strings carry `member_key` or a care manager's name only. Logs are JSON lines |
| Tenancy | Every table carries `tenant_id`. The four member-data tables have it first in their key, every query on them filters on it, and the tenant comes from the verified token only |

## Design choices

- **Postgres.** The work is upserts with a condition and small indexed reads, and the merge needs transactions. One
  `INSERT ... ON CONFLICT` statement can be read and tested. What it gives up is in the architecture note.
- **Plain SQL, no ORM.** The upsert rules are the point of the service, so they are written out.
- **Pure merge and order code.** `MergeRules` and `OutreachOrder` have no database and no framework, so the tests run
  in milliseconds, and one test class runs them over the real export files.
- **Auth.** The service is an OAuth2 resource server. It checks the JWT's signature, expiry and audience, refuses a token with no expiry, and reads the
  tenant from the `tenant` claim. For this demo it trusts one RSA public key (`demo-jwt-public.pem`) and the tokens
  above. To plug in an identity provider, set `SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_ISSUER_URI` and set
  `JWT_PUBLIC_KEY_LOCATION` to an empty value. That path is configured but was not exercised in this build.

Checked on the deployed service: an expired token, a token with no expiry, a token for another audience and a token signed with another
key each get 401. A valid token with no `tenant` claim gets 403. A valid token of another tenant gets 404 for an
Oak Meridian member.

## Stretch items

- **Metrics.** `/actuator/prometheus` has ingest counters by result and the time of the last good ingest, for lag.
- **Dead letters.** A row that fails validation is skipped, counted in its run and stored in `rejected_record` with
  its row number, `member_key` and reason. The rest of the file still loads, and a replay adds no second dead letter. The bundled files have no such row.
- **Audit trail.** Every golden record returns `source_member_keys`, the source rows that formed it. Every source row
  keeps the id of the ingest run that last wrote it, and every run keeps the file's hash.

## Assumptions

1. A tenant is one client organisation. Oak Meridian is the tenant `oak-meridian`.
2. Two rows are one person when last name, birth year and phone are equal. First names are not compared.
3. The golden ID is the lowest `member_key` of the group, and that row gives the plain fields such as the first name.
4. When the rows of a merged person name two care managers, the member is on the list of each of them, flagged as a
   conflict, until someone decides. The lookup shows both candidates.
5. A blank `outreach_opt_out` counts as opted out, and so does any value that is not one of the known codings.
6. `pending`, and any status the code does not know, is not on a list.
7. `risk_tier` has no stated direction, so it is stored and returned but not used in the list order.
8. A member whose last outcome is `wrong_number` stays on the list with `needs_phone_update = true`.
9. A `closes_gap` claim closes a gap when its `service_date` is on or after the `snapshot_date` of the newest export that lists that gap.
10. The files say `snapshot_date` 2026-12-14 and the scenario says 2026-12-20. The file's date is used.
11. Sources only export files, so consent changes arrive in an export. An opt-out is applied as soon as it is ingested.
12. Of two versions of one claim (same member, code and service date), the one received later is the newer one.

## Data issues found

| # | Issue | Evidence | What the service does |
|---|---|---|---|
| 1 | Member rows carry no event time | Only the page's `snapshot_date` | The snapshot date is the event time |
| 2 | Two snapshot dates | Scenario 2026-12-20, files 2026-12-14 | The file's date is used |
| 3 | Seven opt-out codings | "N" 41, "0" 27, blank 25, "no" 16, "TRUE" 3, "Y" 2, "yes" 1 | Mapped in `Normalizer`; a blank is opted out |
| 4 | One person under two keys | Three pairs share last name, birth year and phone, with a nickname | Merged; both keys find the golden record |
| 5 | Merged pairs disagree on care manager | Two pairs, with equal dates | On both care managers' lists, flagged |
| 6 | A merged pair disagrees on open gaps | One row has one gap, the other has two | The gaps of both rows are kept |
| 7 | Claims are newer than the member export | Four closing claims dated after the snapshot | The claim closes the gap |
| 8 | A claim sits on a nickname key | One claim | It reaches the golden record through the key link |
| 9 | Claims arrive late | One claim was received 33 days after its service date | `service_date` is the event time |
| 10 | Phone numbers are shared | 75 of 115 rows share a number | Phone alone never merges |
| 11 | Deceased rows look contactable | Three rows with open gaps and no opt-out | The status check runs first |
| 12 | A status that the kickoff did not name | `pending`, one row | Only `active` is listed |
| 13 | `risk_tier` has no direction | The dictionary says only "risk stratification level" | Not used in the order |
| 14 | Many `wrong_number` outcomes | 18 of 115 rows, 9 of the listed members | Listed, with a flag |
| 15 | A non-ASCII care manager name | "Engström K." | UTF-8 end to end; a test counts that care manager's list |

On these files: 115 member rows become 112 golden records. Off the lists are 3 deceased members, 1 pending member,
and 30 active members who are opted out (25 of them by a blank).
78 members are on outreach lists, one of them on two lists (the care-manager conflict). `BundledFilesTest` asserts these numbers.

## Known risks

- **Wrong merge.** Two different people who share last name, birth year and phone, such as twins on one phone,
  become one golden record. One of them then gets no call, and their open gaps are mixed. The files hold no such case.
- **Double call.** A member with a care-manager conflict is on two lists, so two care managers may both call.
- **Blank opt-out.** Counting a blank as opted out keeps 25 members off the lists. It is one mapping in `Normalizer`.
- **A rejected row hides its news.** A row that fails validation goes to the dead letters, and the member keeps
  its last good row. If the rejected row carried a new opt-out, it is not applied until a valid row arrives.
- **Open status view.** `/admin/status` answers without a token so that reviewers can read it, and then it shows
  the demo tenant only. A real deployment would put it behind an operator role.
- **Demo tokens.** They live 30 days and are public. A real identity provider issues short-lived tokens.
- **Free hosting.** Render's free instance sleeps after 15 idle minutes and then answers HTTP 502 for up to two minutes.
  The service calls its own URL every ten minutes to stay awake (`SelfCall`). The free database expires on 2027-01-28.

## Cut list

- No endpoint to upload an export; the service loads the bundled files. The ingest code takes any file text.
- No stewardship queue API. Conflicts are flagged and counted, not worked.
- No read audit trail (who looked up which member), which a compliance officer would ask for.
- No token expiry shorter than the demo's 30 days, no token revocation, no roles inside a tenant.
- No HTTP-level tests of the API; the endpoints were checked with `curl` against the deployed service.
- No row-level security in Postgres; tenant scoping is in every query.
- Dead letters keep the reason and the `member_key` only, and there is no re-drive.
- No outcome write-back (`POST /v1/outcomes`), no pagination on the filter, no rate limiting.

## Architecture note: 5M records per tenant

Today one process reads a file, upserts its rows and rebuilds the tenant's golden records in one transaction.
At 5M rows per tenant I would split that into three stages joined by a queue that is partitioned by tenant.

1. **Receive.** The API stores the export page in object storage and enqueues a pointer with the tenant and the
   file's hash. A hash already loaded is acknowledged without work.
2. **Load.** Workers stream a page and upsert in batches of about 1,000 rows, keeping the newest event date.
   Each batch emits the match keys it touched.
3. **Merge.** Workers recompute only the touched match keys, not the whole tenant. The match key is indexed.

Consent is the exception. An opt-out goes on a priority queue and is applied first, because it must land within
seconds. The rest can be nightly.

**Backpressure.** Workers pull; nothing is pushed at them. Queue depth and the age of the oldest message are the
signals. The receive API answers 429 with Retry-After when the depth passes a limit, the batch size shrinks when
write latency rises, and one merge at a time per tenant keeps a large tenant from starving the others. A row that
fails validation goes to the dead-letter table with a reason.

**Reads.** Lookups and lists read stored golden records through indexes on `(tenant_id, member_key)` and
`(tenant_id, care_manager)`, so reads do not grow with the tenant. The p95 target is untested.

**What Postgres gives up.** Writes go through one primary, so write throughput has a ceiling, and a tenant-wide
rebuild holds a lock. Partitioning by tenant and read replicas stretch it; past that I would shard by tenant.
It also gives up fuzzy matching, since the merge key is exact, and schema-free ingestion, since a new source
field needs a migration.

## AI-usage note

I used an AI coding assistant (Kiro) throughout. Before the stage clock it set up the Codespace, the Render
database and a throwaway deploy test, profiled the five export files, and laid out options for each design
decision. I chose the rules: the merge key, the care-manager hold, the blank opt-out, the list order and the
auth approach. On the clock the assistant wrote the code, the tests, the Dockerfile and the first draft of this
README from those decisions, and it ran the build, push and deploy commands in my Codespace and my Render
account. Near the end it ran a code review with three fresh AI reviewers and fixed their findings. The counts in this README come from tests that run on the real files.
