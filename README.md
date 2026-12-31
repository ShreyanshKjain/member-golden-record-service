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

The member API needs a JWT in the `Authorization` header. The two tokens below are for this demo only: they are
public, guard synthetic data and live 30 days from 2026-12-30. In a real deployment the identity provider issues a
token per tenant, and a token carries only the tenant it was granted.

```bash
BASE=https://member-golden-record-service.onrender.com
# Tenant oak-meridian, which owns the export files:
TOKEN=eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJkZW1vLWlzc3VlciIsImF1ZCI6Im1lbWJlci1nb2xkZW4tcmVjb3JkLXNlcnZpY2UiLCJzdWIiOiJkZW1vLWNsaWVudC1vYWstbWVyaWRpYW4iLCJ0ZW5hbnQiOiJvYWstbWVyaWRpYW4iLCJpYXQiOjE3OTg2NDgxMDAsImV4cCI6MTgwMTI0MDEwMH0.gUGlhZJUMaxJBmz8FD9JMHzLdqEiDF1MzS0YDqQM92YZVqCxCef14q3KK11WeCWAVkp1Glhx2-bAsTU857EbChSZ0EfqLAJdGFqrB07eW2t8r_dDSjW8i5xh8VISgoWTl1JFpRu4H0NX0suVfoAH_Nn7E9ODXq0CfGW8jbdhtf9MU5ko6zuEvInPcGKKNpQhovx7YyfBxtgpw69wnMBc4Dswr3F1k3pFtSKhId4dPI50etnYyh5UNB6axNJeCh8b0AXLG_2zxunfMqFwA_KbnB-89XWkxk6ZN9jv8t0Xv80rcq9MZrbe0NiaOFe4obeTmSW49xFQQx4XQpRIz516Mw
# Tenant pine-valley, which has no data. It shows tenant isolation:
OTHER=eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJkZW1vLWlzc3VlciIsImF1ZCI6Im1lbWJlci1nb2xkZW4tcmVjb3JkLXNlcnZpY2UiLCJzdWIiOiJkZW1vLWNsaWVudC1waW5lLXZhbGxleSIsInRlbmFudCI6InBpbmUtdmFsbGV5IiwiaWF0IjoxNzk4NjQ4MTAwLCJleHAiOjE4MDEyNDAxMDB9.mVSWi02mZvcXKt1QqTbsiouWnNPeURnDNjb-jcwzSy2RGF4UO9TYgGjqra1TB1YhsqFoh9au1eFZs11MrfIsD5wkYnEDrRdTezHBRkL8H4d6YboHkFGYO2KCf1bJC_mgvUGgelWzEBQo8RyCMfQ0xomUD7ZCF0RtIWlH8Y6vrGBEIo5vTHhzIOhfVJdzxzpG8VWyGPbqbbOCc-jJ4at9XVkfTJZL1hKJmjrEdC4ZKFkASpph1UbKyJtetrmWVN4ZAAW404vhNRdu_ZuteyO4MMgtY6lYDWQb5hH6BsUOGWQtg2IfaZ-cGImNEWJPxSvUCD-LxLwboXbvNmnTYtEUuw

curl -s -H "Authorization: Bearer $TOKEN" $BASE/v1/members/SYN-M-455594          # lookup by ID (the second key of a merged pair finds its golden record)
curl -s -H "Authorization: Bearer $TOKEN" -G $BASE/v1/members --data-urlencode "care_manager=Alvarez R."
curl -s -H "Authorization: Bearer $TOKEN" -G $BASE/v1/outreach-list --data-urlencode "care_manager=Alvarez R." --data-urlencode "limit=5"
curl -s -H "Authorization: Bearer $TOKEN" -G $BASE/v1/todays-20 --data-urlencode "care_manager=Alvarez R."   # today's 20 of one care manager
curl -s -H "Authorization: Bearer $TOKEN" -G $BASE/v1/todays-20 --data-urlencode "care_manager=Alvarez R." --data-urlencode "as_of=2026-12-01"   # the same list on a day with no boost
curl -s -H "Authorization: Bearer $TOKEN" $BASE/v1/care-managers
curl -s -X POST -H "Authorization: Bearer $TOKEN" $BASE/v1/ingest/replay         # replays the four files: every row comes back unchanged
curl -s -o /dev/null -w '%{http_code}\n' -H "Authorization: Bearer $OTHER" $BASE/v1/members/SYN-M-455594   # 404: another tenant sees nothing
curl -s -o /dev/null -w '%{http_code}\n' $BASE/v1/care-managers                  # 401: no token
```

## Run it locally

```bash
docker compose up --build                            # Postgres 17 plus the service on http://localhost:8080
./mvnw test                                          # 58 tests that need no database
SPRING_DATASOURCE_PASSWORD=<password> ./mvnw test    # plus 10 tests against a PostgreSQL on localhost:5432
```

The test workflow runs all 68 tests on every push, with a PostgreSQL service.

The service loads the bundled export files (`src/main/resources/exports`) at every start. So every start is
also a replay, and `/admin/status` shows it as runs with zero changes.

## API

| Call | What it returns |
|---|---|
| `GET /v1/members/{member_key}` | The golden record. Any source `member_key` of a merged person finds it |
| `GET /v1/members?care_manager=` | Every golden record of that care manager, listed or not, with the reason when it is off the list. A member with a care-manager conflict shows under each of its care managers |
| `GET /v1/outreach-list?care_manager=&limit=` | The members that may be contacted, in priority order, with their rank. `limit` must be 1 or more |
| `GET /v1/todays-20?care_manager=&as_of=&measure_year_end=` | The 20 members that care manager calls first today, from their own panel, with each score |
| `GET /v1/care-managers` | The care managers of the tenant, with member counts |
| `POST /v1/ingest/replay` | Replays the bundled files and returns the counts of each run. One replay runs at a time; a second call gets 409 |
| `GET /admin/status` | Open. Ingest runs and counts of one tenant. Numbers only, no member data. Without a token it shows the demo tenant; with a token it shows the token's tenant |
| `GET /health`, `GET /ready` | Open. Readiness also checks the database |
| `GET /metrics` | Open. Includes `golden_ingest_rows_total{result=...}` and `golden_ingest_last_success_epoch_seconds` (lag is now minus this value) |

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
| Privacy | Logs are JSON lines with counts, run ids and row numbers, and no member data. A URL or query string carries a `member_key` or a care manager's name only |
| Tenancy | Every table carries `tenant_id`. The four member-data tables have it first in their key, every query on them filters on it, and the tenant comes from the verified token only |

## Today's 20

`GET /v1/todays-20?care_manager=` returns the 20 members that care manager calls first, from their own panel.
It only reads the golden records. The outreach list keeps its order, its fields and its shape.

- **Score.** `risk_tier` times open gaps, plus the whole weeks since the last logged contact (0 to 12; never
  contacted counts as 12). When the measure year closes in under 30 days, each open gap adds 6. Ties go to
  `member_key`. A missing `risk_tier` counts as 1.
- **Days.** The days left are the cutoff date minus the reference date, in calendar days. 29 days gets the boost.
  30 and 31 days do not, and neither does a day after the cutoff.
- **Dates.** The reference date ("today") is an input: the `as_of` parameter, then `TODAYS20_AS_OF`, then the
  snapshot date of the tenant's newest export. It is never the wall clock, so a past snapshot gives the same 20
  every time. For these files it is 2026-12-14, the files' date, not the scenario's 2026-12-20. The cutoff is the
  `measure_year_end` parameter, then `MEASURE_YEAR_END` (default 2026-12-31).
- **Who is in it.** The same members as the outreach list: no opted-out, deceased or pending member, and only
  golden records, never a merged-away key. A member called this week stays, with 0 weeks. A `wrong_number`
  member stays, flagged `needs_phone_update`. A member with two care managers is in both top 20s.
- **Roll back.** Set `BOOST_ENABLED=false` and restart. `BOOST_PER_OPEN_GAP` changes the 6.
- **Deferred.** The outreach list still orders by open gaps. Moving it to this score is a separate decision.

## Design choices

- **Postgres.** The work is upserts with a condition and small indexed reads, and the merge needs transactions. One
  `INSERT ... ON CONFLICT` statement can be read and tested. It gives up write throughput past one primary, fuzzy matching and schema-free ingestion.
- **Plain SQL, no ORM.** The upsert rules are the point of the service, so they are written out, all in one class (`GoldenStore`).
- **Pure merge and order code.** `MergeRules` and `OutreachOrder` have no database and no framework, so the tests run
  in milliseconds, and one test class runs them over the real export files.
- **List order in code.** Today a list is sorted in memory by `OutreachOrder`. At scale the order moves into the
  database: one row per member and care manager, an index on
  `(tenant_id, care_manager, open_gap_count desc, golden_id)` and `order by ... limit`, so a call reads only
  `limit` rows. A date-based boost would bring the sort back.
- **Auth.** The service is an OAuth2 resource server. It checks the JWT's signature, expiry and audience, refuses a token with no expiry, and reads the
  tenant from the `tenant` claim. For this demo it trusts one RSA public key (`demo-jwt-public.pem`) and the tokens
  above. To plug in an identity provider, set `SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_ISSUER_URI` and set
  `JWT_PUBLIC_KEY_LOCATION` to an empty value. That path is configured but was not exercised in this build.

## Stretch items

- **Metrics.** `/metrics` has ingest counters by result and the time of the last good ingest, for lag.
- **Dead letters.** A row that fails validation is skipped, counted and stored in `rejected_record` with its row
  number, `member_key` and reason. The rest of the file still loads, and a replay adds no second dead letter.
- **Audit trail.** A golden record returns `source_member_keys`. Each source row keeps its last ingest run, and
  each run keeps the file's hash.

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
- **Free hosting.** The free instance sleeps when idle, so the service calls its own URL every ten minutes
  (`SelfCall`). The free database expires on 2027-01-28.

## Cut list

- No endpoint to upload an export; the service loads the bundled files. The ingest code takes any file text.
- No stewardship queue API. Conflicts are flagged and counted, not worked.
- No read audit trail (who looked up which member), which a compliance officer would ask for.
- No token expiry shorter than the demo's 30 days, no token revocation, no roles inside a tenant.
- No HTTP-level tests of the API; the endpoints were checked with `curl` against the deployed service.
- No row-level security in Postgres; tenant scoping is in every query.
- Dead letters keep the reason and the `member_key` only, and there is no re-drive.
- No outcome write-back (`POST /v1/outcomes`), no pagination on the filter, no rate limiting.

## AI-usage note

I used Claude to plan the work in stages and then asked it to write the code for every stage, while it was writing the code of next stage I was reviewing its previous stage code to save the time since we had tight deadline on this and then at last, I asked it to incorporate my comments into the code and fix it.
