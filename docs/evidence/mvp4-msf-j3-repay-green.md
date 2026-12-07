# MVP-4 Evidence Pack — MSF-J3-REPAY (Kaneo MSF-25 / Epic MSF-24)

## 1. Summary
- **Milestone:** `MVP-4` (`MSF-J3-REPAY`, v0.4)
- **Branch:** `feat/msf-25-mvp4-j3-repay` (based on `e8e452606a4add59783c5d311b3dfd28b038d9d7`)
- **Outcome:** Instalment repayment in `/dashboard/`, late-payment zero interest with charity-only segregation, fail-closed `409` payment guard before signature, idempotent retry (`Idempotency-Key`), CWE-639 case owner/signer BOLA isolation, and zero-penalty early settlement (`SETTLED`).
- **Shippability Score Progression (`tools/score.py`):**
  - `v0.1`: `2/2` (`100.0%`, `shippable=YES`)
  - `v0.2`: `14/23` (`64.1%`)
  - `v0.3`: `22/34` (`68.1%`)
  - `v0.4`: `27/39` (`72.4%`, `P0 pass=81.5%`, `Gates=ok`, `MVP-4 MSF-J3-REPAY = 5/5 PASS`)

## 2. Red-Phase Baseline & Locked Grader Integrity
- **Red Baseline Commit:** `1ee8662aa83e6b274d474642cee2950be5f39277` (Cucumber `5 failed`, UI `Missing #payInstalmentBtn`).
- **Red Baseline Log:** `/Users/alicopur/grok-handover/orders/mvp4-MSF-J3-REPAY-baseline-red.log`
- **Locked Grader Verification (`shasum -a 256 -c .eval.sha256` -> 8/8 `OK`):**
  - `3369e8232b36e1c07009e5a07323392b97240691bdf4213f859a52399295a5fc  src/test/resources/features/msf/06_msf_j3_repay.feature`
  - `7cd7b331423058b3c4d827b1a810be86f669319296ed4c57912bcf2b94afe847  src/test/java/com/masrufi/framework/acceptance/MsfJ3RepaySteps.java`
  - `2630858d6a4c546c54ed74ba76168a13c81e75d38e2c4bee6c205aae0ffecd11  e2e/msf-j3-repay.mjs`
  - `248e35f23bf2993b5516d535be1e12101c4d6bf98e04f0d7e449cb1de5ba5de5  src/test/resources/features/msf/05_msf_j2_cancel.feature`
  - `d25281d59c0de26847a4c9c55ad5f4c17b96c7ed8c87bfd909e6ac54a9c1e099  src/test/java/com/masrufi/framework/acceptance/MsfJ2CancelSteps.java`
  - `cdd29271319ced9dd2dbc340bf70e19986ba1beccbd3784d15cee158b240fc4b  e2e/msf-j2-cancel.mjs`
  - `39c563fe3fba1b2c3dfb8cff20e073986f4d17f6ce8ad03417d5a366e9ddca59  e2e/msf-j1-sign.mjs`
  - `31f2c302c5455b578bca6a06d8553f46febb5e43192d32ac1088495185f34a92  src/test/resources/features/msf/04_msf_j1_sign.feature`

## 3. Cumulative Gate Results (Local `msf-dev` & Testcontainers)
- **`gradle clean check --no-daemon`:** `tests=133, failures=0, errors=0, skipped=12` (PASS)
- **JaCoCo Coverage:** Line `93.36% (3753/4020)`, Class `100.00% (153/153)`, Branch `72.44% (920/1270)` (gate `>=85%` PASSED)
- **`RunMsfAcceptanceSuite` (`@mvp or @mvp2 or @mvp3 or @mvp4`):** `total=39, executed_passed=27, deferred_preexisting=12, failures=0`
- **Cumulative Playwright UI Journeys (`msf-dev` PostgreSQL 17 + Redis + Local OIDC FAPI2/DPoP):**
  - `MSF-J1` (`e2e/murabaha-journey.mjs`): `7/7` PASS
  - `MSF-J1-SIGN` (`e2e/msf-j1-sign.mjs`): `6/6` PASS
  - `MSF-J2-CANCEL` (`e2e/msf-j2-cancel.mjs`): `5/5` PASS
  - `MSF-J3-REPAY` (`e2e/msf-j3-repay.mjs`): `5/5` PASS

## 4. Clean-Shell Verification Commands
```bash
REPO_DIR="${REPO_DIR:-.}"
BASE_URL="${BASE_URL:-http://127.0.0.1:18200}"
AUTH_CREDS_FILE="${AUTH_CREDS_FILE:?AUTH_CREDS_FILE required}"
cd "$REPO_DIR"
shasum -a 256 -c .eval.sha256
gradle clean check --no-daemon
gradle test --tests com.masrufi.framework.acceptance.RunMsfAcceptanceSuite -Dcucumber.filter.tags="@mvp or @mvp2 or @mvp3 or @mvp4" --no-daemon
curl -sf "$BASE_URL/actuator/health"
BASE_URL="$BASE_URL" AUTH_CREDS_FILE="$AUTH_CREDS_FILE" node e2e/murabaha-journey.mjs
BASE_URL="$BASE_URL" AUTH_CREDS_FILE="$AUTH_CREDS_FILE" node e2e/msf-j1-sign.mjs
BASE_URL="$BASE_URL" AUTH_CREDS_FILE="$AUTH_CREDS_FILE" node e2e/msf-j2-cancel.mjs
BASE_URL="$BASE_URL" AUTH_CREDS_FILE="$AUTH_CREDS_FILE" node e2e/msf-j3-repay.mjs
```

## 5. Twelve-Factor App Compliance Table
| # | Factor | Status | Evidence / Implementation |
|---|---|---|---|
| I | Codebase | PASS | Single git repo `COPUR/MasruFi_Framework`, branch `feat/msf-25-mvp4-j3-repay` -> PR #16 to `main`. |
| II | Dependencies | PASS | Explicit Gradle `build.gradle` & `e2e/package.json`; Docker multi-stage build. |
| III | Config | PASS | All secrets/URLs/ports read from env (`MSF_ENV_FILE`, `DATABASE_URL`, `FAPI2_*`, `MSF_LOCAL_*`). Zero hardcoded secrets. |
| IV | Backing services | PASS | PostgreSQL 17, Redis 7, Kafka attached via env URLs (`docker-compose.yml`). |
| V | Build, release, run | PASS | Multi-stage `Dockerfile` (`bootJar` -> pinned runtime), strict separation. |
| VI | Processes | PASS | Stateless Spring Boot app; idempotency, payments, charity donations & outbox persisted in PostgreSQL (`V1`–`V5`). |
| VII | Port binding | PASS | Self-contained HTTP server bound via `${SERVER_PORT:-8080}` (`127.0.0.1:18200:8080`). |
| VIII | Concurrency | PASS | Optimistic/transactional DB state transitions + idempotency store handle concurrent retries safely. |
| IX | Disposability | PASS | Fast startup (~28s), Spring Boot graceful shutdown drains Tomcat/Kafka/Hikari cleanly. |
| X | Dev/prod parity | PASS | Flyway `V5` DDL verified on both H2 2.3 unit suite and PostgreSQL 17 Docker/Testcontainers. |
| XI | Logs | PASS | Structured logs written directly to stdout/stderr without container log files or secret leakage. |
| XII | Admin processes | PASS | Flyway `V5` runs automatically as controlled startup migration; tests & `tools/score.py` execute as isolated processes. |
