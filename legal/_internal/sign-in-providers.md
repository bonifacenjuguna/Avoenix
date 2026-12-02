# Sign-in providers

## Google (Cloud Console, OAuth consent screen)

| Field | Value |
|---|---|
| App home page | {{site}} |
| Privacy policy link | {{site}}/privacy |
| Terms of service link | {{site}}/terms |
| Scopes | none beyond the default sign-in (openid, profile) |

**Heads-up:** Google may refuse a `*.vercel.app` address as an authorised domain because it is a shared suffix. If it does, buy a domain, add it to Vercel (Settings, Domains), change `site` in `config.json`, and everything (website, app links, these URLs) follows from that one line.
