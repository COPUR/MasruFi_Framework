# FAPI 2.0 Automatic Security Interceptors (SEC-T35 / MSF-8)

## Overview

All `/api/**` endpoints in `MasruFi_Framework` are protected automatically (fail-closed) by a layered FAPI 2.0 + RFC 9449 DPoP security pipeline consisting of the Servlet authentication filter and a 3-stage Spring MVC interceptor chain configured in `Fapi2WebMvcConfig`.

Endpoints do not need to opt in manually to receive protection: any current or future controller mapped under `/api/**` (including `MurabahaJourneyController`, `AIAssistantRestController`, and `LoanController`) is validated automatically. Explicit `@DPoPSecured` and `@FAPISecured` annotations additionally enforce validation on non-`/api/**` handlers when used.

## Pipeline Architecture

```mermaid
sequenceDiagram
    participant Client
    participant Filter as Fapi2AuthenticationFilter
    participant SecInt as Fapi2ControllerSecurityInterceptor (order 1)
    participant IdemInt as Fapi2IdempotencyHeaderInterceptor (order 2)
    participant RespInt as Fapi2ResponseHeadersInterceptor (order 3)
    participant Audit as AuditService
    participant Ctrl as API Controller

    Client->>Filter: HTTP Request (/api/**)
    Filter->>Filter: Verify Bearer/DPoP JWS + RFC 9449 DPoP proof + UUID X-FAPI-Interaction-ID
    alt Invalid token or DPoP proof
        Filter-->>Client: 401 Problem Details + WWW-Authenticate: DPoP
    else Authenticated
        Filter->>SecInt: Forward with SecurityContext
        SecInt->>SecInt: Fail-closed /api/** + @DPoPSecured + @FAPISecured check<br/>Validate canonical UUID, X-FAPI-Auth-Date, X-FAPI-Customer-IP-Address<br/>Attach Fapi2SecurityContext
        alt Header or DPoP check failed
            SecInt->>Audit: logSecurityViolation (REQUIRES_NEW)
            SecInt-->>Client: 401/400 RFC 9457 Problem Details
        else Valid
            SecInt->>IdemInt: Next interceptor
            IdemInt->>IdemInt: For POST/PUT/PATCH verify Idempotency-Key / X-Idempotency-Key<br/>(non-blank, <=128 chars, no ISO controls, no conflict)
            alt Idempotency header invalid
                IdemInt->>Audit: logSecurityViolation (REQUIRES_NEW)
                IdemInt-->>Client: 400 RFC 9457 Problem Details
            else Valid or safe method
                IdemInt->>RespInt: Next interceptor
                RespInt->>RespInt: Apply Cache-Control: no-store, Pragma: no-cache,<br/>X-Content-Type-Options: nosniff, X-Frame-Options: DENY,<br/>Referrer-Policy: no-referrer, echo X-FAPI-Interaction-ID
                RespInt->>Ctrl: Invoke controller method
                Ctrl-->>Client: Response with FAPI 2.0 security headers
            end
        end
    end
```

## Components

| Order | Class | Responsibility |
| --- | --- | --- |
| Servlet Filter | `Fapi2AuthenticationFilter` | Cryptographic RS256/ES256 JWT + RFC 9449 DPoP proof (`cnf.jkt`, `ath`, `htm`, `htu`, `jti` replay) across all `/api/**` paths. |
| MVC Interceptor 1 | `Fapi2ControllerSecurityInterceptor` | Automatic fail-closed `/api/**` + annotation enforcement for DPoP authentication, canonical UUID `X-FAPI-Interaction-ID`, `X-FAPI-Auth-Date`, `X-FAPI-Customer-IP-Address`, `WWW-Authenticate: DPoP`, safe violation auditing, and `Fapi2SecurityContext` creation. |
| MVC Interceptor 2 | `Fapi2IdempotencyHeaderInterceptor` | Automatic validation of `Idempotency-Key` / `X-Idempotency-Key` on mutating requests (`POST`, `PUT`, `PATCH`), rejecting missing, blank, conflicting, oversized (>128), or control-char keys with RFC 9457 Problem Details and audit logging. |
| MVC Interceptor 3 | `Fapi2ResponseHeadersInterceptor` | Automatic banking-grade response headers (`Cache-Control: no-store`, `Pragma: no-cache`, `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`) and `X-FAPI-Interaction-ID` echo before response commit. |
| Request Context | `Fapi2SecurityContext` | Immutable request-scoped record attached under `Fapi2SecurityContext.REQUEST_ATTRIBUTE`. |
