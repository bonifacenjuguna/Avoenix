# Open items before release

1. **Placeholders.** Done: owner (Boniface Njuguna), email and country (Kenya) are filled in `config.json`. **Confirm the country** is the one whose law should govern the Terms. Keep running `node site/build.mjs --strict` before a release.
2. **Lawyer review.** These documents are drafts built from what the app does. Have them reviewed for your country, especially Terms (liability, governing law) and Privacy.
3. **Domain spelling.** The site is set to avoenix.vercel.app (matches the app name). Change `site` in `config.json` if yours differs.
4. **Account deletion.** The account doc says there is no account deletion in this version. Play may require an in-app way to delete an account and a web deletion URL for apps that let people create one, even a local one. Check the current Account deletion policy; adding a "Delete account" button is the safe path.
5. **Accessibility on Play.** See store-submission.md. Decide the distribution channel.
6. **Prominent disclosure screen** before the Accessibility settings jump (not built).
7. **Full dependency list.** licenses.md is hand-written for direct dependencies. Add a Gradle licence-report plugin to list transitive ones before release.
8. **Age rule.** The documents say 13+ (16+ where the law says). Confirm that is the age you want.
9. **Website cookies page** says no analytics. Update it the day you add any.
