# CLAUDE.md: rules for any agent working in this repo

You are the **implementer**. A senior developer (in a separate chat) wrote the specification in `docs/`. Your job is to build exactly what the spec says.

## Hard rules (never break these)

1. **No git writes. Ever.** Do not run `git init`, `git add`, `git commit`, `git push`, `git branch`, `git checkout`, `git reset`, `git stash`, `git merge`, `git rebase`, or any other command that changes git state. The user does all commits. Read-only commands (`git status`, `git diff`, `git log`) are fine if git is installed.
2. **Follow the docs.** The spec is the source of truth:
   - [docs/IMPLEMENTATION_PLAN.md](docs/IMPLEMENTATION_PLAN.md): phases, tasks, acceptance criteria, progress checklist
   - [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): stack, structure, config, deployment
   - [docs/BACKEND_SPEC.md](docs/BACKEND_SPEC.md): models, API, AI prompt, validation rules, duplicates
   - [docs/FRONTEND_SPEC.md](docs/FRONTEND_SPEC.md): the UI
   - [docs/TEST_DATA_SPEC.md](docs/TEST_DATA_SPEC.md): sample invoices and expected values
3. **If the spec is wrong, unclear or impossible** (e.g. an API changed or a model name no longer exists): stop, explain the problem, propose the smallest fix, and ask the user before deviating. Record every agreed deviation in the "Deviations log" at the bottom of `docs/IMPLEMENTATION_PLAN.md`.
4. **One phase at a time.** At the end of each phase: run the build and tests, run the app if the phase says so, tick the checklist in `IMPLEMENTATION_PLAN.md`, then **stop** and report to the user:
   - what you built
   - the commands you ran and their real output (pass/fail)
   - the list of files created or changed
   - a suggested commit message for the user to use
   Then wait for the user to say "next phase".
5. **Never commit secrets.** API keys and connection strings live only in `.env` (git-ignored) or in hosting environment variables. Never print a key in output or logs.
6. **Never invent test results.** `docs/VERIFICATION_LOG.md` records only what actually happened.
7. **Keep it simple.** No extra frameworks, libraries or features beyond the spec. Plain Java, plain HTML/CSS/JS.

## Environment facts (Windows 11, PowerShell 5.1)
- JDK 21 is installed. **Maven is not installed**, so always use the wrapper: `.\mvnw.cmd ...`
- `curl.exe`, `tar.exe` and Microsoft Edge (`C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe`) are available.
- Python, Node and Docker are **not** installed and are not needed.
- PowerShell 5.1: no `&&`. Use `;` or `if ($?) { ... }`.
- The app runs on http://localhost:8080. Start it in the background when you need to test it, and stop it when you're done.
