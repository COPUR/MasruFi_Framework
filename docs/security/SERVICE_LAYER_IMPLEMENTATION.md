# Service Layer Implementation (SEC-T36 / MSF-6)

## Overview

This document describes the application service layer introduced under `com.masrufi.framework.application.service` for `MasruFi_Framework`.

> **Baseline note (`main @3761419`):** `SecureLoanController.java` is referenced in `docs/security/SECURITY_FINDINGS_AND_TODOS.md` (Task 36), but is not yet present under `src/main/java`. The service layer is implemented against `MasruFi_Framework`'s existing `QardHassanLoan` aggregate and `QardHassanLoanRepository`, exposing FAPI-correlated, authorization-checked, and idempotent service contracts ready for `SecureLoanController` integration.

## Components

- **`LoanService`**: Loan origination (`createLoan`), authorized retrieval (`getLoan`, `getLoansByBorrower`, `getLoansByLender`, `getRemainingBalance`), and Sharia-compliant Qard Hassan repayment allocation (`applyRepayment` — principal-only, zero riba/interest, voluntary excess tracked as `voluntaryHiba`).
- **`PaymentService`**: Banking-compliant payment execution (`processPayment`) with per-key idempotency (`X-Idempotency-Key` replay and conflict detection), FAPI correlation validation (`X-FAPI-Interaction-ID`), and authorized payment queries (`getPaymentById`, `getPaymentByIdempotencyKey`, `getPaymentHistory`).
- **DTOs & Exceptions**: `CreateLoanCommand`, `LoanSummary`, `ProcessPaymentCommand`, `PaymentAllocation`, `PaymentReceipt`, `LoanNotFoundException`, `UnauthorizedLoanAccessException`, `PaymentValidationException`, `IdempotencyConflictException`.

## Payment Execution Flow

```mermaid
sequenceDiagram
    participant Controller as SecureLoanController (planned)
    participant PaymentSvc as PaymentService
    participant LoanSvc as LoanService
    participant Repo as QardHassanLoanRepository

    Controller->>PaymentSvc: processPayment(command, privilegedRole)
    PaymentSvc->>PaymentSvc: Validate X-FAPI-Interaction-ID & X-Idempotency-Key
    alt Replayed X-Idempotency-Key (matching payload)
        PaymentSvc-->>Controller: Return existing PaymentReceipt
    else Replayed X-Idempotency-Key (conflicting payload)
        PaymentSvc-->>Controller: Throw IdempotencyConflictException
    else New X-Idempotency-Key
        PaymentSvc->>LoanSvc: applyRepayment(loanId, payerId, amount, privilegedRole, fapiId)
        LoanSvc->>Repo: findById(loanId)
        LoanSvc->>LoanSvc: Authorize actor, validate currency, compute principal/hiba allocation
        LoanSvc->>Repo: save(updatedLoan)
        LoanSvc-->>PaymentSvc: PaymentAllocation
        PaymentSvc-->>Controller: PaymentReceipt (COMPLETED)
    end
```
