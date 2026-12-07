(() => {
  const state = {
    agentToken: null,
    agentDpop: null,
    agentSubject: null,
    mandateId: null,
    caseId: null,
    nextInstallmentNumber: 1,
  };

  const b64u = (buf) => {
    const bytes = buf instanceof Uint8Array ? buf : new Uint8Array(buf);
    let bin = "";
    for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
    return btoa(bin).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
  };

  const jsonB64u = (obj) => b64u(new TextEncoder().encode(JSON.stringify(obj)));

  async function generateDpopKeyPair() {
    const kp = await crypto.subtle.generateKey(
      { name: "ECDSA", namedCurve: "P-256" },
      false,
      ["sign", "verify"]
    );
    const jwk = await crypto.subtle.exportKey("jwk", kp.publicKey);
    return {
      privateKey: kp.privateKey,
      publicJwk: { kty: "EC", crv: "P-256", x: jwk.x, y: jwk.y },
    };
  }

  async function buildDpopProof(dpopKeyPair, method, url, accessToken) {
    const tokenBytes = new TextEncoder().encode(accessToken);
    const athHash = await crypto.subtle.digest("SHA-256", tokenBytes);
    const header = { typ: "dpop+jwt", alg: "ES256", jwk: dpopKeyPair.publicJwk };
    const claims = {
      jti: crypto.randomUUID(),
      htm: method.toUpperCase(),
      htu: url.split("?")[0],
      iat: Math.floor(Date.now() / 1000),
      ath: b64u(athHash),
    };
    const signingInput = `${jsonB64u(header)}.${jsonB64u(claims)}`;
    const sig = await crypto.subtle.sign(
      { name: "ECDSA", hash: "SHA-256" },
      dpopKeyPair.privateKey,
      new TextEncoder().encode(signingInput)
    );
    return `${signingInput}.${b64u(sig)}`;
  }

  async function issueToken(username, password) {
    const dpopKeyPair = await generateDpopKeyPair();
    const res = await fetch("/oauth/token", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ username, password, dpopJwk: dpopKeyPair.publicJwk }),
    });
    const body = await res.json().catch(() => ({}));
    if (!res.ok) {
      throw new Error(body.error_description || `Login failed (${res.status})`);
    }
    return { token: body.access_token, subject: body.subject, roles: body.roles, dpopKeyPair };
  }

  async function fapiCallRaw(session, method, path, payload, idempotencyKey) {
    const fullUrl = `${window.location.origin}${path}`;
    const dpop = await buildDpopProof(session.dpopKeyPair, method, fullUrl, session.token);
    const headers = {
      Authorization: `DPoP ${session.token}`,
      DPoP: dpop,
      "X-FAPI-Interaction-ID": crypto.randomUUID(),
      traceparent: "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
    };
    if (idempotencyKey) {
      headers["Idempotency-Key"] = idempotencyKey;
    }
    if (payload !== undefined) {
      headers["Content-Type"] = "application/json";
    }
    const res = await fetch(path, {
      method,
      headers,
      body: payload !== undefined ? JSON.stringify(payload) : undefined,
    });
    const data = await res.json().catch(() => ({}));
    return { ok: res.ok, status: res.status, data };
  }

  async function fapiCall(session, method, path, payload, idempotencyKey) {
    const res = await fapiCallRaw(session, method, path, payload, idempotencyKey);
    if (!res.ok) {
      throw new Error(res.data.detail || `API ${method} ${path} failed (${res.status})`);
    }
    return res.data;
  }

  function showError(id, msg) {
    const el = document.getElementById(id);
    if (!msg) {
      el.style.display = "none";
      el.textContent = "";
    } else {
      el.style.display = "block";
      el.textContent = msg;
    }
  }

  async function refreshOutbox() {
    if (!state.agentToken || !state.caseId) return;
    const snap = await fapiCall(
      { token: state.agentToken, dpopKeyPair: state.agentDpop },
      "GET",
      `/api/v1/msf/murabaha/outbox?caseId=${encodeURIComponent(state.caseId)}`
    );
    const list = document.getElementById("outboxList");
    list.innerHTML = "";
    for (const evt of snap.events || []) {
      const li = document.createElement("li");
      li.textContent = `${evt.ceType} | id=${evt.ceId} | traceparent=${evt.traceparent}`;
      list.appendChild(li);
    }
  }

  async function loadHealth() {
    try {
      const res = await fetch("/actuator/health");
      const data = await res.json();
      document.getElementById("healthBadge").textContent = `Health: ${data.status || "DOWN"}`;
    } catch {
      document.getElementById("healthBadge").textContent = "Health: DOWN";
    }
  }

  document.getElementById("signInBtn").addEventListener("click", async () => {
    showError("authError", "");
    try {
      const username = document.getElementById("operatorUser").value.trim();
      const password = document.getElementById("operatorPassword").value;
      const issued = await issueToken(username, password);
      state.agentToken = issued.token;
      state.agentDpop = issued.dpopKeyPair;
      state.agentSubject = issued.subject;
      document.getElementById("sessionStatus").textContent =
        `Authenticated as ${issued.subject} (DPoP-bound, roles: ${issued.roles.join(", ")})`;
      document.getElementById("runAgentFlowBtn").disabled = false;
      document.getElementById("runShariaCheckBtn").disabled = false;
    } catch (err) {
      showError("authError", err.message);
    }
  });

  document.getElementById("runAgentFlowBtn").addEventListener("click", async () => {
    showError("journeyError", "");
    document.getElementById("signerIdValue").textContent = "-";
    document.getElementById("signatureRefValue").textContent = "-";
    document.getElementById("guardOutcome").textContent = "-";
    document.getElementById("scheduleTotalValue").textContent = "-";
    document.getElementById("outstandingBalanceValue").textContent = "-";
    document.getElementById("generateScheduleBtn").disabled = true;
    document.getElementById("payInstalmentBtn").disabled = true;
    document.getElementById("settleEarlyBtn").disabled = true;
    state.nextInstallmentNumber = 1;
    try {
      const session = { token: state.agentToken, dpopKeyPair: state.agentDpop };
      const runTag = crypto.randomUUID().slice(0, 8);
      const expiresAt = new Date(Date.now() + 86400_000).toISOString();
      const mandate = await fapiCall(session, "POST", "/api/v1/msf/mandates", {
        agentId: state.agentSubject,
        customerId: "cust-1",
        scopes: ["msf:murabaha:request", "msf:murabaha:screen", "msf:murabaha:contract", "msf:murabaha:schedule"],
        maxFinancingMinor: 20000000,
        dailyAggregateCapMinor: 20000000,
        currency: "AED",
        allowedAssetCategories: ["VEHICLE"],
        expiresAt,
      }, `ui-mnd-${runTag}`);
      state.mandateId = mandate.mandateId;
      document.getElementById("mandateIdValue").textContent = mandate.mandateId;

      const created = await fapiCall(session, "POST", "/api/v1/msf/murabaha/requests", {
        mandateId: mandate.mandateId,
        customerId: "cust-1",
        assetCategory: "VEHICLE",
        assetDescription: "Toyota Camry Murabaha Asset",
        supplierRef: "sup-1",
        costPriceMinor: 10000000,
        proposedMarkupMinor: 800000,
        currency: "AED",
        installmentCount: 24,
        shariaRuleVersion: "SB-MUR-2026.1",
      }, `ui-req-${runTag}`);
      state.caseId = created.caseId;
      document.getElementById("caseIdValue").textContent = created.caseId;
      document.getElementById("caseStatus").textContent = created.status;

      const screened = await fapiCall(session, "POST", `/api/v1/msf/murabaha/requests/${created.caseId}/screen`, {
        mandateId: mandate.mandateId,
        supplierOwnershipVerified: true,
        fixedNonCompoundingPrice: true,
      }, `ui-scr-${runTag}`);
      document.getElementById("caseStatus").textContent = screened.status;

      const prepared = await fapiCall(session, "POST", `/api/v1/msf/murabaha/requests/${created.caseId}/contract`, {
        mandateId: mandate.mandateId,
        assetAcquisitionRef: `acq-${runTag}`,
      }, `ui-ctr-${runTag}`);
      await refreshOutbox();
      document.getElementById("caseStatus").textContent = prepared.status;
      document.getElementById("signContractBtn").disabled = false;
      document.getElementById("agentSignAttemptBtn").disabled = false;
      document.getElementById("preSignScheduleAttemptBtn").disabled = false;
      document.getElementById("revokeMandateBtn").disabled = false;
    } catch (err) {
      showError("journeyError", err.message);
    }
  });

  document.getElementById("signContractBtn").addEventListener("click", async () => {
    showError("journeyError", "");
    try {
      const signerUser = document.getElementById("signerUser").value.trim();
      const signerPass = document.getElementById("signerPassword").value;
      const signer = await issueToken(signerUser, signerPass);
      const runTag = crypto.randomUUID().slice(0, 8);
      const res = await fapiCallRaw(
        { token: signer.token, dpopKeyPair: signer.dpopKeyPair },
        "POST",
        `/api/v1/msf/murabaha/requests/${state.caseId}/sign`,
        {
          humanSignerId: signer.subject,
          signatureReference: `hitl-sig-${runTag}`,
          approved: true,
        },
        `ui-sign-${runTag}`
      );
      if (!res.ok) {
        document.getElementById("guardOutcome").textContent =
          `HTTP ${res.status} (${res.data.code || res.data.detail || "Conflict"})`;
        await refreshOutbox();
        return;
      }
      const signed = res.data;
      document.getElementById("signerIdValue").textContent = signed.humanSignerId || "-";
      document.getElementById("signatureRefValue").textContent = signed.signatureReference || "-";
      await refreshOutbox();
      document.getElementById("caseStatus").textContent = signed.status;
      document.getElementById("generateScheduleBtn").disabled = false;
    } catch (err) {
      showError("journeyError", err.message);
    }
  });

  document.getElementById("revokeMandateBtn").addEventListener("click", async () => {
    showError("journeyError", "");
    try {
      const signerUser = document.getElementById("signerUser").value.trim();
      const signerPass = document.getElementById("signerPassword").value;
      const signer = await issueToken(signerUser, signerPass);
      const runTag = crypto.randomUUID().slice(0, 8);
      const res = await fapiCallRaw(
        { token: signer.token, dpopKeyPair: signer.dpopKeyPair },
        "POST",
        `/api/v1/msf/mandates/${state.mandateId}/revoke`,
        { reason: "Customer revoked mandate via operator console" },
        `ui-revoke-${runTag}`
      );
      document.getElementById("guardOutcome").textContent =
        `HTTP ${res.status} (${res.data.revoked ? "Mandate revoked" : (res.data.code || res.data.detail || "Error")})`;
      const agentSession = { token: state.agentToken, dpopKeyPair: state.agentDpop };
      const current = await fapiCall(agentSession, "GET", `/api/v1/msf/murabaha/requests/${state.caseId}`);
      document.getElementById("caseStatus").textContent = current.status;
      await refreshOutbox();
    } catch (err) {
      showError("journeyError", err.message);
    }
  });

  document.getElementById("agentSignAttemptBtn").addEventListener("click", async () => {
    showError("journeyError", "");
    try {
      const session = { token: state.agentToken, dpopKeyPair: state.agentDpop };
      const runTag = crypto.randomUUID().slice(0, 8);
      const res = await fapiCallRaw(
        session,
        "POST",
        `/api/v1/msf/murabaha/requests/${state.caseId}/sign`,
        {
          humanSignerId: state.agentSubject,
          signatureReference: `agent-sig-${runTag}`,
          approved: true,
        },
        `ui-ag-sign-${runTag}`
      );
      document.getElementById("guardOutcome").textContent =
        `HTTP ${res.status} (${res.data.code || res.data.detail || "Forbidden"})`;
      const current = await fapiCall(session, "GET", `/api/v1/msf/murabaha/requests/${state.caseId}`);
      document.getElementById("caseStatus").textContent = current.status;
      await refreshOutbox();
    } catch (err) {
      showError("journeyError", err.message);
    }
  });

  document.getElementById("preSignScheduleAttemptBtn").addEventListener("click", async () => {
    showError("journeyError", "");
    try {
      const session = { token: state.agentToken, dpopKeyPair: state.agentDpop };
      const runTag = crypto.randomUUID().slice(0, 8);
      const firstDueDate = new Date(Date.now() + 30 * 86400_000).toISOString().slice(0, 10);
      const res = await fapiCallRaw(
        session,
        "POST",
        `/api/v1/msf/murabaha/requests/${state.caseId}/schedule`,
        {
          mandateId: state.mandateId,
          firstDueDate,
        },
        `ui-presch-${runTag}`
      );
      document.getElementById("guardOutcome").textContent =
        `HTTP ${res.status} (${res.data.code || res.data.detail || "Conflict"})`;
      const current = await fapiCall(session, "GET", `/api/v1/msf/murabaha/requests/${state.caseId}`);
      document.getElementById("caseStatus").textContent = current.status;
      await refreshOutbox();
    } catch (err) {
      showError("journeyError", err.message);
    }
  });

  document.getElementById("generateScheduleBtn").addEventListener("click", async () => {
    showError("journeyError", "");
    try {
      const session = { token: state.agentToken, dpopKeyPair: state.agentDpop };
      const runTag = crypto.randomUUID().slice(0, 8);
      const firstDueDate = new Date(Date.now() + 30 * 86400_000).toISOString().slice(0, 10);
      const scheduled = await fapiCall(
        session,
        "POST",
        `/api/v1/msf/murabaha/requests/${state.caseId}/schedule`,
        {
          mandateId: state.mandateId,
          firstDueDate,
        },
        `ui-sch-${runTag}`
      );
      const totalMinor = (scheduled.installments || []).reduce((acc, item) => acc + (item.amountMinor || 0), 0);
      const balanceMinor = scheduled.outstandingBalanceMinor ?? totalMinor;
      document.getElementById("scheduleTotalValue").textContent = `${(totalMinor / 100).toFixed(2)} ${scheduled.currency}`;
      document.getElementById("outstandingBalanceValue").textContent = `${(balanceMinor / 100).toFixed(2)} ${scheduled.currency}`;
      state.nextInstallmentNumber = 1;
      document.getElementById("payInstalmentBtn").disabled = false;
      document.getElementById("settleEarlyBtn").disabled = false;
      await refreshOutbox();
      document.getElementById("caseStatus").textContent = scheduled.status;
    } catch (err) {
      showError("journeyError", err.message);
    }
  });

  document.getElementById("payInstalmentBtn").addEventListener("click", async () => {
    showError("journeyError", "");
    try {
      const signerUser = document.getElementById("signerUser").value.trim();
      const signerPass = document.getElementById("signerPassword").value;
      const customer = await issueToken(signerUser, signerPass);
      const runTag = crypto.randomUUID().slice(0, 8);
      const instNo = state.nextInstallmentNumber || 1;
      const paid = await fapiCall(
        { token: customer.token, dpopKeyPair: customer.dpopKeyPair },
        "POST",
        `/api/v1/msf/murabaha/requests/${state.caseId}/instalments/${instNo}/pay`,
        { daysLate: 0 },
        `ui-pay-${instNo}-${runTag}`
      );
      state.nextInstallmentNumber = instNo + 1;
      await refreshOutbox();
      document.getElementById("outstandingBalanceValue").textContent =
        `${((paid.outstandingBalanceMinor ?? 0) / 100).toFixed(2)} ${paid.currency}`;
      document.getElementById("guardOutcome").textContent =
        `Paid #${instNo} (${(paid.amountPaidMinor / 100).toFixed(2)} ${paid.currency}, interest=${paid.interestAccruedMinor})`;
      document.getElementById("caseStatus").textContent = paid.status;
    } catch (err) {
      showError("journeyError", err.message);
    }
  });

  document.getElementById("settleEarlyBtn").addEventListener("click", async () => {
    showError("journeyError", "");
    try {
      const signerUser = document.getElementById("signerUser").value.trim();
      const signerPass = document.getElementById("signerPassword").value;
      const customer = await issueToken(signerUser, signerPass);
      const runTag = crypto.randomUUID().slice(0, 8);
      const settled = await fapiCall(
        { token: customer.token, dpopKeyPair: customer.dpopKeyPair },
        "POST",
        `/api/v1/msf/murabaha/requests/${state.caseId}/settle`,
        { ruleVersion: "SB-MUR-2026.1" },
        `ui-settle-${runTag}`
      );
      await refreshOutbox();
      document.getElementById("outstandingBalanceValue").textContent =
        `${((settled.outstandingBalanceMinor ?? 0) / 100).toFixed(2)} ${settled.currency}`;
      document.getElementById("guardOutcome").textContent =
        `Settled ${(settled.settlementAmountMinor / 100).toFixed(2)} ${settled.currency} (penalty=${((settled.earlySettlementPenaltyMinor ?? 0) / 100).toFixed(2)})`;
      document.getElementById("caseStatus").textContent = settled.status;
      document.getElementById("payInstalmentBtn").disabled = true;
      document.getElementById("settleEarlyBtn").disabled = true;
    } catch (err) {
      showError("journeyError", err.message);
    }
  });

  document.getElementById("runShariaCheckBtn").addEventListener("click", async () => {
    showError("journeyError", "");
    try {
      const session = { token: state.agentToken, dpopKeyPair: state.agentDpop };
      const rawAsset = (document.getElementById("shariaAssetInput").value || "").trim();
      const ruleInput = (document.getElementById("shariaRuleInput").value || "").trim();
      const runTag = crypto.randomUUID().slice(0, 8);
      const expiresAt = new Date(Date.now() + 86400_000).toISOString();
      const mandate = await fapiCall(session, "POST", "/api/v1/msf/mandates", {
        agentId: state.agentSubject,
        customerId: "cust-1",
        scopes: ["msf:murabaha:request", "msf:murabaha:screen", "msf:murabaha:contract", "msf:murabaha:schedule"],
        maxFinancingMinor: 20000000,
        dailyAggregateCapMinor: 20000000,
        currency: "AED",
        allowedAssetCategories: ["COMMODITY", "VEHICLE"],
        expiresAt,
      }, `ui-sharia-mnd-${runTag}`);

      const lowerAsset = rawAsset.toLowerCase();
      const assetCategory = (lowerAsset.includes("car") || lowerAsset.includes("vehicle"))
        ? "VEHICLE"
        : "COMMODITY";
      const assetDescription = lowerAsset === "alcohol" ? "ALCOHOL beverage inventory" : rawAsset;

      const created = await fapiCall(session, "POST", "/api/v1/msf/murabaha/requests", {
        mandateId: mandate.mandateId,
        customerId: "cust-1",
        assetCategory,
        assetDescription,
        supplierRef: "sup-1",
        costPriceMinor: 5000000,
        proposedMarkupMinor: 400000,
        currency: "AED",
        installmentCount: 12,
        shariaRuleVersion: ruleInput,
      }, `ui-sharia-req-${runTag}`);

      const screenRes = await fapiCallRaw(
        session,
        "POST",
        `/api/v1/msf/murabaha/requests/${created.caseId}/screen`,
        {
          mandateId: mandate.mandateId,
          supplierOwnershipVerified: true,
          fixedNonCompoundingPrice: true,
        },
        `ui-sharia-scr-${runTag}`
      );

      const contractRes = await fapiCallRaw(
        session,
        "POST",
        `/api/v1/msf/murabaha/requests/${created.caseId}/contract`,
        {
          mandateId: mandate.mandateId,
          assetAcquisitionRef: `acq-sharia-${runTag}`,
        },
        `ui-sharia-ctr-${runTag}`
      );

      const caseResp = await fapiCall(session, "GET", `/api/v1/msf/murabaha/requests/${created.caseId}`);
      const outboxResp = await fapiCall(
        session,
        "GET",
        `/api/v1/msf/murabaha/outbox?caseId=${encodeURIComponent(created.caseId)}`
      );
      const hasPrepared = (outboxResp.events || []).some(
        (evt) => evt.ceType === "evt.msf.murabaha.contract-prepared.v1"
      );

      let outcomeLabel = "APPROVED";
      if (ruleInput.includes("DRAFT") || (screenRes.status === 422 && caseResp.status === "REQUESTED")) {
        outcomeLabel = "BLOCKED";
      } else if (caseResp.status === "SHARIA_REJECTED") {
        outcomeLabel = "REJECTED";
      }

      document.getElementById("shariaGuardStatus").textContent = caseResp.status;
      document.getElementById("shariaGuardDetail").textContent =
        `outcome=${outcomeLabel} | screenHttp=${screenRes.status} | contractHttp=${contractRes.status} | contractPreparedEvent=${hasPrepared}`;
    } catch (err) {
      showError("journeyError", err.message);
    }
  });

  loadHealth();
})();
