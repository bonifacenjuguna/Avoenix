-- Avoenix admin database (Neon Postgres). The API creates these automatically on first use;
-- this file is here so you can read the model or run it by hand in the Neon SQL editor.

create table if not exists users (
  sub            text primary key,                 -- Google account ID
  email          text    not null default '',
  email_verified boolean not null default false,
  google_name    text    not null default '',
  display_name   text    not null default '',
  country        text    not null default '',
  sign_ins       integer not null default 0,
  created_at     timestamptz not null default now(),
  last_seen      timestamptz not null default now()
);

create table if not exists installs (
  id          uuid primary key,                    -- the random ID the app made on that phone
  user_sub    text not null references users(sub) on delete cascade,
  key_hash    text not null,                       -- SHA-256 of the install's private key (the key itself is never stored)
  model       text    not null default '',
  android     text    not null default '',
  app_version text    not null default '',
  app_code    integer not null default 0,
  opens       integer not null default 1,
  first_seen  timestamptz not null default now(),
  last_seen   timestamptz not null default now()
);
create index if not exists installs_user_idx on installs (user_sub);

create table if not exists rate_limits (
  key      text primary key,
  count    integer not null,
  reset_at timestamptz not null
);
