# MSF-17 Local Journey & Smoke Evidence

- **Date (Asia/Dubai):** 2026-12-06 02:29 +04:00
- **Repository / Branch / PR:** `COPUR/MasruFi_Framework` / `feat/msf-17-murabaha-proof-compose` ([PR #9](https://github.com/COPUR/MasruFi_Framework/pull/9))
- **Verified Code SHA:** `1758110ab54224ef813d222a6d2e6fbdeccb4487` (+ clean-shell `e2e` packaging fix)
- **Service Endpoint:** `http://127.0.0.1:18200/dashboard/` (`GET /actuator/health` -> `{"status":"UP"}`)
- **Heavy Slot Protocol:** `~/grok-handover/tools/mac_guard.sh` (`ok: true`, `load1=9.18`, `free_pct=65`), guarded by `MSF.lock` (released on exit)

## 1. Live Browser UI + FAPI2/DPoP Journey Smoke (`e2e/murabaha-journey.mjs`)

- **Clean-shell install (once per worktree):**
  `PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1 npm --prefix /Users/alicopur/grok-handover/worktrees/msf-proof/e2e ci --no-audit --no-fund`
- **Clean-shell journey command (verified from `/tmp` with `env -i PATH="$PATH" HOME="$HOME"`):**
  `BASE_URL=http://127.0.0.1:18200 AUTH_CREDS_FILE=/Users/alicopur/grok-handover/deploy/msf-deliverable/operator.credentials node /Users/alicopur/grok-handover/worktrees/msf-proof/e2e/murabaha-journey.mjs`
- **Result:** **7/7 PASS** (`0` failed, exit `0`, artifact: `docs/evidence/msf-17-smoke-result.json`)
- **Steps verified against live Docker Compose stack (`msf-dev-app-1`, `msf-dev-postgres-1`, `msf-dev-redis-1`):**
  1. `J1_same_origin_dashboard`: `url=http://127.0.0.1:18200/dashboard/ health=Health: UP`
  2. `J2_unauth_fail_closed`: `status=401`
  3. `J3_bad_password_refused`: `Invalid operator credentials`
  4. `J4_agent_dpop_login`: `Authenticated as agent-1 (DPoP-bound, roles: ROLE_MSF_AGENT, ROLE_SHARIA_AUDITOR, ROLE_LOAN_OFFICER)`
  5. `J5_murabaha_prepared`: `caseId=mrb-5d99c067-171`
  6. `J6_human_signer_hitl`: `CONTRACT_SIGNED`
  7. `J7_schedule_and_outbox`: `total=108000.00 AED`, ordered CloudEvents sequence verified:
     `evt.msf.murabaha.requested.v1 -> evt.msf.murabaha.audit.v1 -> evt.msf.murabaha.sharia-screened.v1 -> evt.msf.murabaha.audit.v1 -> evt.msf.murabaha.contract-prepared.v1 -> evt.msf.murabaha.audit.v1 -> evt.msf.murabaha.contract-signed.v1 -> evt.msf.murabaha.audit.v1 -> evt.msf.murabaha.schedule-generated.v1 -> evt.msf.murabaha.audit.v1`

## 2. Cucumber MSF MVP Acceptance Suite (`RunMsfAcceptanceSuite`, Testcontainers Postgres + Kafka + Redis)

- **Command:** `gradle test --tests com.masrufi.framework.acceptance.RunMsfAcceptanceSuite -Dcucumber.filter.tags='(@mvp and @smoke) or @msf' --no-daemon`
- **Result:** **BUILD SUCCESSFUL in 32s** — **9/9 active scenarios PASS** (`0` failed; `12` deferred `@gap` / future-wave ADM scenarios intentionally skipped via `TestAbortedException` in `MsfSteps.java`):
  - Active `@p0` (`5/5` PASS): `Request, screen, contract, human signature and schedule` (`@smoke @mvp-v0.1`), `The agent cannot sign on the customer's behalf`, `Schedule cannot be generated before signature`, `Sharia screening fails closed` (x2 examples: `alcohol` REJECTED, `DRAFT` BLOCKED).
  - Active `@p1` (`4/4` PASS): `Mandate limits and revocation are enforced` (x2 examples: `250000.00` rejected, `revoked` forbidden), `Repeated request with the same idempotency key creates one case`, `The murabaha service conforms to its OpenAPI contract` (`@adm-g @mvp-v0.1`).

## 3. Full Gradle Check & Coverage Gate (`gradle clean check --no-daemon`)

- **Result:** **BUILD SUCCESSFUL in 46s** (`:test`, `:jacocoTestReport`, `:jacocoTestCoverageVerification` >= `86%` LINE, `:check` all PASS; `92.64%` LINE coverage on full suite).

## 4. Security & Hygiene

- `gitleaks detect --no-banner --log-opts="main..HEAD"`: **0 leaks** (`3` commits scanned, `56.65 KB`).
- `cvedetector-scan --fail-on CRITICAL,KEV`: **PASS** (`0` CRIT/HIGH/KEV, digest-pinned images).
- Zero tracked build artifacts (`*.class`, `build/`, `.gradle/`).
- PR #9 Approvals: **5/5 APPROVE** (`business-architect`, `data-architect`, `application-architect`, `technology-architect`, `cicd-devsecops-agent`).
