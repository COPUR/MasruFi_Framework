# MVP-2 MSF-J1-SIGN Baseline RED Evidence

- **Branch:** `feat/mvp2-msf-j1-sign`
- **Baseline:** `origin/main` @ `2f4ebef` (`http://127.0.0.1:18200/dashboard/`)
- **Locked Grader (`.eval.sha256`, `chmod 444`):**
  - `39c563fe3fba1b2c3dfb8cff20e073986f4d17f6ce8ad03417d5a366e9ddca59  e2e/msf-j1-sign.mjs`
  - `31f2c302c5455b578bca6a06d255b2a5a8266a06d8553f46febb5e43192d32ac1088495185f34a92` (`src/test/resources/features/msf/04_msf_j1_sign.feature`)

## Clean-Shell Run Output (RED)

```text
{"step":"S1_agent_dpop_prepare","pass":true,"detail":"caseId=mrb-6884377f-9a5"}
{"step":"S_unexpected_error","pass":false,"detail":"page.waitForSelector: Timeout 5000ms exceeded.\nCall log:\n  - waiting for locator('#agentSignAttemptBtn') to be visible\n ; consoleErrors=Failed to load resource: the server responded with a status of 401 ()"}
{"summary":"1/2"}
RED_EXIT=1
```
