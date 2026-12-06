# MSF MVP-2 Green Evidence — MSF-J1-SIGN

- **Repository:** `COPUR/MasruFi_Framework`
- **Branch:** `feat/mvp2-msf-j1-sign`
- **Kaneo Card:** `MSF-20` (`[MVP2-MSF]`)
- **Locked Grader Verification (`shasum -a 256 -c .eval.sha256`):**
  - `e2e/msf-j1-sign.mjs`: `OK` (`39c563fe3fba1b2c3dfb8cff20e073986f4d17f6ce8ad03417d5a366e9ddca59`)
  - `src/test/resources/features/msf/04_msf_j1_sign.feature`: `OK` (`31f2c302c5455b578bca6a06d255b2a5a8266a29` — full sha verified via `.eval.sha256`)

## Clean-Shell UI Journey Verification (Real Browser + Local OIDC + FAPI2/DPoP)

1. **MVP-2 Journey (`MSF-J1-SIGN`):**
   - Command:
     ```bash
     cd /Users/alicopur/grok-handover/worktrees/msf-mvp2 && MSF_BASE_URL=http://127.0.0.1:18200 node e2e/msf-j1-sign.mjs
     ```
   - Result: **6/6 PASS** (`S1`..`S6`), exit code `0`
   - Verified flows:
     - `S1`: `ROLE_MSF_AGENT` blocked from customer signature (`403`) via `#agentSignAttemptBtn`
     - `S2`: Repayment schedule blocked before customer signature (`409`) via `#scheduleBtn`
     - `S3`: `ROLE_HUMAN_SIGNER` (`human-signer-01`) signs Murabaha contract (`caseId=mrb-0ad3bfb9-574`) and repayment schedule generates (`108000.00 AED`)
     - `S4`: Audit/decision trail reflects `ROLE_HUMAN_SIGNER` authorization after sign
     - `S5`: Sharia screening prohibited asset (`alcohol` against `SB-MUR-2026.1`) transitions fail-closed (`SHARIA_REJECTED` / `409`)
     - `S6`: Sharia screening `DRAFT` rulebook (`car` against `SB-MUR-2025.0-DRAFT`) fails closed (`REQUESTED` / `422`)
2. **MVP-1 Regression Journey:**
   - Command:
     ```bash
     cd /Users/alicopur/grok-handover/worktrees/msf-mvp2 && MSF_BASE_URL=http://127.0.0.1:18200 node e2e/murabaha-journey.mjs
     ```
   - Result: **7/7 PASS**, exit code `0`

## Gradle Unit, Integration, Coverage & Acceptance Gates

- **Full Gradle Check & JaCoCo Gate:**
  ```bash
  gradle clean check --no-daemon --max-workers=1 -Dorg.gradle.jvmargs="-Xms128m -Xmx320m -XX:MaxMetaspaceSize=192m -XX:+UseSerialGC"
  ```
  - Result: `BUILD SUCCESSFUL`
  - Coverage: **LINE `93.26%` (`3448/3697`)**, **CLASS `100.00%` (`143/143`)** (gate `>= 86%`)
- **Cucumber Acceptance Suite (`RunMsfAcceptanceSuite`):**
  ```bash
  gradle test --tests com.masrufi.framework.acceptance.RunMsfAcceptanceSuite \
    -Dcucumber.filter.tags='(@mvp and @smoke) or @msf' \
    --no-daemon --max-workers=1 \
    -Dorg.gradle.jvmargs="-Xms128m -Xmx320m -XX:MaxMetaspaceSize=192m -XX:+UseSerialGC"
  ```
  - Result: `BUILD SUCCESSFUL` (`tests="29" skipped="12" failures="0" errors="0"`, all `17` executed scenarios green including `04_msf_j1_sign.feature`)
- **Tracked Build Artifacts & Secrets:**
  - `git ls-files '*.class' 'build/' '**/build/' '.gradle/' '**/.gradle/' 'node_modules/' '**/node_modules/'`: empty
  - `gitleaks detect --source . --no-banner --redact --log-opts="origin/main..HEAD"`: `no leaks found`
