# Release checklist

Every release or document change:

1. Edit the `.md` file in `legal/app` or `legal/web`. Bump `version` and `updated` in its front matter.
2. If the change matters to users, add a line to `legal/web/changelog.md` and raise the date in `config.json` ("effective").
3. `cd legal && node site/build.mjs --strict` must pass.
4. Commit and push. Vercel redeploys the site. The next app build bundles the same files.
5. If a document's meaning changed (not just wording), make sure the in-app text and the store forms still match: Play Data safety and the Google consent screen.
6. Before a store release: no REPLACE left, licenses.md matches `app/build.gradle.kts`, the version in the app matches `CHANGELOG.md`.
7. App release: follow `releases/README.md`, then `node tools/release/release.mjs check` must print ok.
