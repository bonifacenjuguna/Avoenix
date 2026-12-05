# Admin dashboard

A private page at **https://avoenix.vercel.app/admin** shows who has signed in to Avoenix. It is not linked from anywhere: type the address.
Sign in with the admin username and password you set in Vercel (below). There is no default password.

## What the dashboard can do

- **Overview**: live user count, 7/14/30-day growth chart (new per day or running total), a "needs attention" list, latest activity, countries and versions.
- **Users**: search, country and status filters with counts, sortable columns, tick several people to export or delete them together, and a detail drawer per person.
- **Growth**: weekly retention (who came back after 1, 7 and 14 days), a sign-in-to-active drop-off view and sign-ups by weekday.
- **Devices**: app, Android and phone breakdowns, plus who still needs the newest version.
- **Search or jump anywhere** with `/` or Ctrl/Cmd+K. On phones the sidebar becomes a bottom tab bar and the table turns into cards.

## What the app sends

Only after a successful Google sign-in, and only if the person signs in. Nothing is sent otherwise.

| Sent | Why |
|---|---|
| Google sign-in token (checked with Google, never stored) | Proves the sign-in is real |
| Google ID, name, email, email verified | Identify the user |
| Display name, random install ID | Match installs to a user |
| Phone make and model, Android version, app version and build | Compatibility and update stats |
| Country (from the request IP, via Vercel; the IP itself is not stored) | Where users are |

While signed in, the app sends a small "still here" ping (at most every 6 hours) with app version and display name so "last seen" and "active users" work.
It never sends flows, files, recordings, notifications or app lists. The person can delete their record in the app (Account, Remove my record from Avoenix servers), and you can delete anyone in the dashboard.

## Setup (once)

1. **Vercel project**: Root Directory must be `legal` (already how the site deploys).
2. **Database**: Vercel dashboard, Storage, add **Neon** (Postgres; the free plan is enough) and connect it to the project. This adds `DATABASE_URL` (`POSTGRES_URL` also works). The tables (`users`, `installs`, `rate_limits`) are created automatically the first time the API runs; `legal/db/schema.sql` shows them if you would rather run it by hand in Neon's SQL editor.
3. **Environment variables** (Settings, Environment Variables, Production):
   - `ADMIN_USERNAME` and `ADMIN_PASSWORD`: choose a long password (a 4-word passphrase or 16+ random characters).
   - `GOOGLE_WEB_CLIENT_ID`: the same Web client ID you put in `local.properties` as the app's Google Web client ID (ends in `.apps.googleusercontent.com`).
   - Optional `ADMIN_SESSION_SECRET`: any 32+ character random string. If you skip it, the session key is derived from the username and password, so changing the password also signs out every open admin session.
4. **Redeploy** (Vercel installs the one dependency, `@neondatabase/serverless`, from `legal/package.json`), open `/admin` and sign in. The page never shows setup details to visitors: if something is missing, sign-in says it is unavailable, and the missing variable names appear in **Vercel → your project → Logs** (look for `[avoenix-admin] missing environment variables`).
5. Optional check against your real database: `cd legal && npm install && DATABASE_URL="postgres://..." npm run selftest`. It makes one test user, checks everything and deletes it.

## Security notes

- The password is only ever compared on the server (constant time). Failed logins are limited to 6 per 15 minutes per address, with a site-wide ceiling, and every failure is delayed.
- The session is a signed cookie, `HttpOnly`, `Secure`, `SameSite=Strict`, valid 8 hours. Changing actions (delete) also need a header that other websites cannot send.
- The page is `noindex`, has no inline scripts or styles (strict content-security policy), and builds every row with DOM calls, so user-supplied names cannot run code.
- Each install's private key is stored only as a SHA-256 hash. Keys and hashes never reach the dashboard.
- The Google token is verified by Google's `tokeninfo` endpoint and its audience must equal `GOOGLE_WEB_CLIENT_ID`.

## Files

| Path | Role |
|---|---|
| `legal/api/app/register.js`, `ping.js`, `delete.js` | Endpoints the app calls |
| `legal/api/admin/login.js`, `logout.js`, `session.js`, `data.js`, `users.js` | Endpoints the dashboard calls |
| `legal/api/_lib/` | Neon connection and rate limits (`db.js`), all SQL (`store.js`), sessions, Google check |
| `legal/db/schema.sql`, `selftest.mjs` | Table definitions, and a check you can run against your own database |
| `legal/site/admin.html`, `admin.js`, `admin.css` | The dashboard |
| `app/.../account/ServerSync.kt` | The app's side (register, ping, delete) |

## Troubleshooting environment variables

Nothing here is hard-coded: the API only reads `process.env`, so the values must exist in Vercel.

- **"Already exists" but you cannot see it.** Vercel refuses a name that is already used for an overlapping environment (for example one set for *Production only* blocks adding it for *All Environments*), and a variable saved as **Sensitive** (or added by the Neon integration) is never shown again. Open the variable in the list and **Edit** it (you can set a new value), or delete it and add it again. Also check the environment filter at the top of the list, **Team Settings → Environment Variables** (shared variables), and **Storage → Neon**, which owns `DATABASE_URL`.
- **Find out what is missing**: open `/admin` once, then read **Vercel → your project → Logs**. The line `[avoenix-admin] missing environment variables: ...` lists exactly which names the **Production** deployment does not have. (The public page and `/api/admin/session` deliberately reveal nothing about the setup.) Once you can sign in, the dashboard shows a red banner if `GOOGLE_WEB_CLIENT_ID` is missing.
- Changes only apply to **new** deployments: redeploy after editing variables.

## Limits

The dashboard figures are computed in SQL, but the user table still loads up to 20,000 users at once. Beyond that, make the list a paged query.
