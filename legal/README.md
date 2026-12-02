# Avoenix legal documents

One folder, two outputs.

- **In the app (offline):** every file in `app/` is copied into the app at build time. Open the menu, then Terms and policies.
- **On the website:** the whole folder builds to a static site. Every file in `app/` and `web/` becomes a page.

```
legal/
  config.json      owner, contact email, site address, date. Fill the {{placeholders}} everywhere.
  app/             works offline in the app AND is published on the website
  web/             website only; the app lists it and opens the browser
  site/            website builder, styles (style.css), scripts (app.js, theme.js), logo, mascot, fonts
  _internal/       private notes, never published, never bundled
  package.json     so Vercel and CI know what to run
  vercel.json      Vercel settings, security headers, skip-deploy-when-unchanged
```

## Which folder does a document go in?

| It is... | Put it in |
|---|---|
| Binding or needed before you use a feature (terms, privacy, permission and data disclosures, licences) | `app/` |
| Interactive, changes often, or needs a link someone else must open (data deletion, contact, FAQ, changelog, cookies, about, glossary) | `web/` |

Policies the stores require (privacy, terms, data deletion) are always on the website, because they need a public link. Anything in `app/` is on the website too.

## Add or edit a document

Create `app/my-doc.md` (or `web/`):

```
---
title: My document
summary: One sentence that shows under the title.
group: Privacy and data
order: 5
version: 1.0
updated: 2026-12-01
---
# My document

Text. Use [a link](/privacy) to another document, **bold**, lists and tables.
```

The file name is the web address: `app/my-doc.md` is `/my-doc`. `{{owner}}`, `{{email}}`, `{{site}}`, `{{country}}`, `{{effective}}` fill in from `config.json`.

## What the website has

- **Home** with a plain-language promise, task cards ("Delete my data", "Why these permissions?"), the four sensitive permissions explained, and the full document list with filters.
- **Search** across every document (press `/` or Ctrl/Cmd+K). Add everyday words people might type to `KEYWORDS` in `site/build.mjs` so they find the right page.
- **Every document page** has a side list of all documents, an on-this-page list, reading time, previous/next, related documents, copy link, print and a feedback link.
- **FAQ layout:** put `layout: faq` in a document's front matter and every `###` heading becomes a tap-to-open question.
- **Notes:** a quote starting `> [!NOTE]`, `> [!TIP]` or `> [!WARNING]` becomes a coloured note. A first paragraph starting `**The short version:**` becomes a highlighted box.
- Light and dark appearance (remembered on the visitor's device only), a print layout, a social preview image, `/.well-known/security.txt`, `/legal.json`, `/search.json`, `/sitemap.xml`.
- No external requests. Fonts (Inter) are served from this site, which is why `vercel.json` allows `font-src 'self'` and `connect-src 'self'` (for search).

## Groups

Documents are grouped by the `group:` line in their front matter. The allowed groups, in order, are listed in `GROUP_ORDER` in `site/build.mjs`: Start here, Agreements, Privacy and data, Third parties, Open-source licenses, Support. The build warns about any other name. The Android app keeps its own copy of the order in `LegalScreens.kt`; "Start here" is only used by website documents.

## Build and check

```
cd legal
node site/build.mjs            # builds dist/ and lists problems
node site/build.mjs --strict   # same, but fails on any problem (use before a release)
```

Open `dist/index.html` through any static server (for example `npm run dev`) to preview. It catches a missing field, a broken `/link`, an unknown `{{placeholder}}` and a duplicate document. The app's unit test (`LegalDocsTest`) runs the same kinds of checks in Gradle.

## Put it online (Vercel), once

1. Vercel, Add New Project, import this repository.
2. **Root Directory: `legal`**. Framework: Other. Everything else comes from `vercel.json`.
3. Deploy. From now on every push rebuilds the site. Pushes that do not touch `legal/` skip the build.
4. Change the site address in `config.json` if the Vercel URL is not `avoenix.vercel.app`.

## What the app does with it

`app/build.gradle.kts` has a `syncLegalAssets` task that copies `legal/app`, `config.json` and a small list of the `web/` titles into the app's assets before every build. Nothing needs to be run by hand.

## Public index

The site also publishes `/legal.json` (every document, version and date), `/sitemap.xml` and `/robots.txt`.

## Config

`config.json` also holds `signingSha1` (the release signing certificate), used by the *Download and verify* page. Vercel only sees this folder, so the value is repeated here. The build warns if it differs from `releases/releases.json` when the whole repository is present.
