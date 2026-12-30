-- Every table carries tenant_id, and every key starts with it.

create table ingest_run (
    id              bigserial   primary key,
    tenant_id       text        not null,
    source_file     text        not null,
    record_type     text        not null,
    content_sha256  text        not null,
    event_date      date,
    started_at      timestamptz not null default now(),
    finished_at     timestamptz,
    status          text        not null default 'running',
    rows_read       integer     not null default 0,
    rows_inserted   integer     not null default 0,
    rows_updated    integer     not null default 0,
    rows_unchanged  integer     not null default 0,
    rows_stale      integer     not null default 0,
    rows_rejected   integer     not null default 0,
    golden_created  integer     not null default 0,
    golden_updated  integer     not null default 0,
    golden_removed  integer     not null default 0
);
create index ingest_run_tenant_idx on ingest_run (tenant_id, id desc);

-- Dead letters: a row that failed validation. It keeps the reason and the member_key, never the row itself.
create table rejected_record (
    id          bigserial primary key,
    run_id      bigint    not null references ingest_run (id),
    tenant_id   text      not null,
    row_number  integer   not null,
    member_key  text,
    reason      text      not null
);

-- One row per source member_key, as last exported. The newest event_date wins.
create table source_member (
    tenant_id            text    not null,
    member_key           text    not null,
    event_date           date    not null,
    row_hash             text    not null,
    match_key            text    not null,
    first_name           text,
    last_name            text,
    sex                  text,
    birth_year           integer,
    preferred_language   text,
    phone                text,
    care_manager         text,
    risk_tier            integer,
    open_gaps            text    not null default '',
    last_contact_at      timestamptz,
    last_contact_outcome text,
    opt_out_raw          text,
    enrollment_status    text,
    last_run_id          bigint,
    primary key (tenant_id, member_key)
);
create index source_member_match_idx on source_member (tenant_id, match_key);

create table claim (
    tenant_id     text not null,
    member_key    text not null,
    code          text not null,
    service_date  date not null,
    received_date date,
    note          text,
    last_run_id   bigint,
    primary key (tenant_id, member_key, code, service_date)
);

-- One golden record per person. source_keys is the audit trail of the rows that formed it.
create table golden_member (
    tenant_id               text    not null,
    golden_id               text    not null,
    row_hash                text    not null,
    match_key               text    not null,
    source_keys             text    not null,
    first_name              text,
    last_name               text,
    sex                     text,
    birth_year              integer,
    preferred_language      text,
    phone                   text,
    care_manager            text,
    care_manager_conflict   boolean not null,
    care_manager_candidates text    not null default '',
    risk_tier               integer,
    open_gaps               text    not null,
    open_gap_count          integer not null,
    last_contact_at         timestamptz,
    last_contact_outcome    text,
    needs_phone_update      boolean not null,
    opted_out               boolean not null,
    opt_out_reason          text,
    enrollment_status       text    not null,
    on_outreach_list        boolean not null,
    off_list_reason         text,
    primary key (tenant_id, golden_id)
);
create index golden_member_care_manager_idx on golden_member (tenant_id, care_manager);

-- Any source member_key leads to its golden record.
create table member_link (
    tenant_id  text not null,
    member_key text not null,
    golden_id  text not null,
    primary key (tenant_id, member_key)
);
