# Issue tracker: GitHub

Use GitHub Issues in the repository identified by `git remote -v`. Use `gh` from the repository root. Keep personal records, credentials, and other private data out of issues.

- Publish a spec or ticket with `gh issue create --title "..." --body-file ...`.
- Read the ticket, its labels, and discussion with `gh issue view <number> --comments`.
- Use `gh issue list` and `gh issue edit` to find work and update its labels. Use `gh issue comment` to record decisions and verification results.
- Where supported, add native issue dependencies via `gh api`; otherwise add `Blocked by: #<number>` to the ticket body.
- If GraphQL is unavailable, use the corresponding REST endpoint with `gh api repos/{owner}/{repo}/issues`.

**PRs as a request surface: no.** Use Issues for new requests; use pull requests for review.
