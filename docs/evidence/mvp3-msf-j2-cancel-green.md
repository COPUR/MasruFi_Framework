# MSF MVP-3 Green Evidence — MSF-J2-CANCEL

- **Repository:** `COPUR/MasruFi_Framework`
- **Branch:** `feat/msf-23-mvp3-j2-cancel`
- **Kaneo Card:** `MSF-23` (`[MVP3-MSF]`, epic `MSF-22`, linked `MSF-19` & `MSF-11`)
- **Cumulative Regression Manifest:** `regression/MVP-3.manifest`
- **Locked Grader Verification (`shasum -a 256 -c .eval.sha256`):**
  - `src/test/resources/features/msf/05_msf_j2_cancel.feature`: `OK` (`248e35f23bf2993b5516d535be1e12101c4d6bf98e04f0d7e449cb1de5ba5de5`)
  - `src/test/java/com/masrufi/framework/acceptance/MsfJ2CancelSteps.java`: `OK` (`d25281d59c0de26847a4c9c55ad5f4c17b96c7ed8c87bfd909e6ac54a9c1e099`)
  - `e2e/msf-j2-cancel.mjs`: `OK` (`cdd29271319ced9dd2dbc340bf70e19986ba1beccbd3784d15cee158b240fc4b`)
  - `e2e/msf-j1-sign.mjs`: `OK` (`39c563fe3fba1b2c3dfb8cff20e073986f4d17f6ce8ad03417d5a366e9ddca59`)
  - `src/test/resources/features/msf/04_msf_j1_sign.feature`: `OK` (`31f2c302c5455b578bca6a06d255b2a5a8266a06d8553f46febb5e43192d32ac1088495185f34a92`)

## Clean-Shell UI Journey Verification (Real Browser + Local OIDC + FAPI2/DPoP)

1. **MVP-3 Journey (`MSF-J2-CANCEL`):**
   - Command:
     ```bash
     cd /Users/alicopur/grok-handover/worktrees/msf-mvp2 && BASE_URL=http://127.0.0.1:18200 AUTH_CREDS_FILE=/Users/alicopur/grok-handover/deploy/msf-deliverable/operator.credentials node e2e/msf-j2-cancel.mjs
     ```
   - Result: **5/5 PASS** (`0 -> 1`), exit code `0`
   - Verified flows:
     - `C1_agent_prepare_unsigned`: Agent authenticates via FAPI2/DPoP and prepares unsigned Murabaha case reaching `PENDING_HUMAN_SIGNATURE`
     - `C2_customer_revoke_cancels_unsigned_and_blocks_sign_409`: Customer (`ROLE_HUMAN_SIGNER`) revokes mandate via `#revokeMandateBtn` -> unsigned case transitions to `CANCELLED`, `evt.msf.murabaha.audit.v1` emitted, and subsequent `#signContractBtn` refused (`409`, zero `contract-signed.v1` events)
     - `C3_post_sign_revoke_keeps_signed_and_schedule`: Customer revoking after signing keeps `CONTRACT_SIGNED` intact and `#generateScheduleBtn` succeeds (`SCHEDULE_ACTIVE`, `108000.00 AED`)
     - `C4_over_limit_422_and_revoked_403`: Over-limit financing request refused `422`; revoked mandate request refused `403`
     - `C5_idempotent_retry_single_case`: Retried `POST /api/v1/msf/murabaha/requests` with identical `Idempotency-Key` returns same `caseId` (`201`) with `1` `evt.msf.murabaha.requested.v1` event
2. **Inherited MVP-2 Journey (`MSF-J1-SIGN`):**
   - Command:
     ```bash
     cd /Users/alicopur/grok-handover/worktrees/msf-mvp2 && BASE_URL=http://127.0.0.1:18200 AUTH_CREDS_FILE=/Users/alicopur/grok-handover/deploy/msf-deliverable/operator.credentials node e2e/msf-j1-sign.mjs
     ```
   - Result: **6/6 PASS**, exit code `0`
3. **Inherited MVP-1 Journey (`MSF-J1`):**
   - Command:
     ```bash
     cd /Users/alicopur/grok-handover/worktrees/msf-mvp2 && BASE_URL=http://127.0.0.1:18200 AUTH_CREDS_FILE=/Users/alicopur/grok-handover/deploy/msf-deliverable/operator.credentials node e2e/murabaha-journey.mjs
     ```
   - Result: **7/7 PASS**, exit code `0`

## Cumulative Unit, Integration, Coverage & Acceptance Gates

- **Full Gradle Check & JaCoCo Gate:**
  ```bash
  gradle clean check --no-daemon --max-workers=1 -Dorg.gradle.jvmargs="-Xms128m -Xmx320m -XX:MaxMetaspaceSize=192m -XX:+UseSerialGC"
  ```
  - Result: `BUILD SUCCESSFUL` (`tests=127`, `failures=0`, `errors=0`, `skipped=12` pre-existing)
  - Coverage: **LINE `93.32%` (`3477/3726`)**, **CLASS `100.00%` (`143/143`)** (gate `>= 86%`)
- **Cumulative Cucumber Acceptance Suite (`@mvp or @mvp2 or @mvp3`):**
  ```bash
  gradle test --tests com.masrufi.framework.acceptance.RunMsfAcceptanceSuite \
    -Dcucumber.filter.tags='@mvp or @mvp2 or @mvp3' \
    --no-daemon --max-workers=1 \
    -Dorg.gradle.jvmargs="-Xms128m -Xmx320m -XX:MaxMetaspaceSize=192m -XX:+UseSerialGC"
  ```
  - Result: `BUILD SUCCESSFUL` (`22` executed passed, `12` pre-existing `@gap`/ADM deferred, `0` failures)
- **Tracked Build Artifacts & Secrets:**
  - `git ls-files '*.class' 'build/' '**/build/' '.gradle/' '**/.gradle/' 'node_modules/' '**/node_modules/'`: empty
  - `gitleaks protect --staged --no-banner --redact`: `no leaks found`
