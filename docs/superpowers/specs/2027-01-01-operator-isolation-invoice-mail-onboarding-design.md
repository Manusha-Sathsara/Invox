# Invox — Operator Isolation, Invoice Email + PDF Attachment & Onboarding Hardening Design (Rev 2)

**Date:** 2027-01-01  
**Branch:** `feat/super-admin-portal` (follow-up hardening before PR #39)  
**Status:** Approved (Rev 2 — Security Loophole Closed & Integration Traps Addressed)

---

## 1. Intent & Goals

Address every functional, architectural, and UX issue discovered during the first live Asgardeo + WSO2 APIM 4.7.0 smoke test so Invox operates with production-grade zero-trust separation, tamper-proof invoice email + PDF delivery, and industry-standard onboarding:

1. **Unified Single-Button Sign-In & Strict Super Admin Isolation:** Keep a single **Continue to Sign In** button on `/login` (no separate "Platform Admin" login button). After authentication, detect `InvoxSuperAdmin` eligibility automatically, silently elevate admin scopes via the active Asgardeo SSO session (with a single-shot anti-loop guard), route directly to `/admin`, and strictly isolate platform operators from customer workspaces across both backend and frontend.
2. **Authoritative Styled HTML Invoice Email + Attached PDF:** Unconditionally validate every invoice email against the server-authoritative `InvoiceSnapshot` from `invoice-service` (closing any `attachPdf: false` spoofing/exfiltration path), reject `DRAFT`/`VOID` invoices with `409`, lock recipients strictly to the invoice's `customerEmail`, resolve the authoritative business name via `TenantReadClient`, render a table-based Gmail-safe Invox HTML invoice with dynamic status pill, and attach the rendered OpenPDF file (`INV-XXXX.pdf`) when `attachPdf` is enabled.
3. **Industry-Standard 2-Step Onboarding & Audit Bug Fixes:** Block unauthenticated users from filling out workspace setup before creating/verifying an account, surface pending team invitations during onboarding, fix Tailwind CSS v4 `w-full` cascade overrides in `UiPrimitives.tsx` using `tailwind-merge` v3.2.0, unwrap paged DLQ responses in `pdfApi.listDlq()`, show green status + `PDF` badge for delivered emails, close `CommandPalette` on `Escape`, and document Asgardeo Self-Registration Auto-Login.

### Non-Goals
- Do not add a separate "Sign in as Platform Admin" button on `/login`.
- Do not request `invox:admin:*` scopes on initial normal customer sign-in (preserves zero consent friction for regular users).
- Do not send emails synchronously inside `invoice-service`'s DB transaction (keep email & PDF rendering decoupled through `notification-pdf-service`'s durable `FOR UPDATE SKIP LOCKED` outbox).

---

## 2. Approaches Considered & Selected

### 2.1 Super Admin Login & Workspace Separation
| Approach | Summary | Trade-off | Decision |
|---|---|---|---|
| **A. Strict Operator Isolation + Single-Button Silent Auto-Elevation** | Single login button (`openid profile email`). On `/callback`, if `superAdminEligible && !superAdminActive`, auto-trigger 1-shot `startAdminSignIn()` (uses fresh Asgardeo SSO session, lands on `/admin` in ~300ms with zero extra button). Hide `Back to Workspace` for operators and return `403 PLATFORM_OPERATOR_RESTRICTED` in `tenant-service` on `createWorkspace`, `issueContextToken`, and `acceptInvitation` for `superAdminEligible` principals. | Zero extra login button; zero customer consent prompts; SOC 2 separation of duties; one fast SSO hop on fresh operator sign-in. | **Selected** |
| **B. Request `invox:admin:*` scopes for all logins** | Single redirect for everyone, relying on Asgardeo down-scoping for customers. | Risks OAuth consent prompts or scope rejection on regular customer sign-ins depending on Asgardeo app settings. | Rejected |
| **C. Separate "Platform Admin" login button / Hybrid Workspace** | Operators click a second button and may also own customer workspaces. | Explicitly rejected by user; weakens separation of duties between staff and customer tenants. | Rejected |

### 2.2 Styled HTML Invoice Email + PDF Attachment
| Approach | Summary | Trade-off | Decision |
|---|---|---|---|
| **A. Unconditional Authoritative Snapshot-at-Enqueue + Optional PDF Attachment in `EmailOutboxWorker`** | Every `POST /api/v1/notifications/emails/invoice-issued` requires `invoiceId` (`@NotNull`), fetches the authoritative `InvoiceSnapshot` via `InvoiceReadClient`, validates status is not `DRAFT`/`VOID`, enforces strict recipient lock against `snapshot.customerEmail`, resolves authoritative workspace name via `TenantReadClient` (1s connect / 2s read timeout + graceful fallback), and builds a Gmail-safe table-based Invox HTML invoice from the authoritative snapshot. `attachPdf` (default `true` when omitted, boolean toggle) controls **only** whether `invoice_snapshot_json` + `attachment_filename` are persisted on `notification.email_outbox` (Flyway `V2`) for `EmailOutboxWorker` to render and attach the OpenPDF document. | Zero phishing/spoofing loophole even when `attachPdf: false`; zero-trust safe (worker never holds user tokens); reuses existing `InvoiceReadClient` + `PdfGeneratorService` + `SKIP LOCKED` retry/DLQ; unifies authoritative company name across emailed and downloaded PDFs. | **Selected** |
| **B. Synchronous PDF + SMTP inside `invoice-service`** | `invoice-service` renders PDF and sends SMTP inline during `POST /issue`. | Couples `invoice-service` to SMTP/OpenPDF latency and failures; breaks microservice boundaries. | Rejected |
| **C. Only validate snapshot when `attachPdf: true`** | Legacy client-field fallback when `attachPdf: false`. | Security loophole: allows any workspace issuer to spoof invoice amounts or exfiltrate emails to arbitrary addresses. | Rejected |

---

## 3. Detailed Design

### 3.1 Strict Operator Isolation & Single-Button Auto-Elevation

#### Backend (`tenant-service`)
- Add constant `TenantService.ERROR_CODE_PLATFORM_OPERATOR_RESTRICTED = "PLATFORM_OPERATOR_RESTRICTED"`.
- Enforce strict separation of duties for `principal.superAdminEligible() == true`:
  - `TenantService.createWorkspace(...)` → throw `TenantApiException(HttpStatus.FORBIDDEN, "Platform operator accounts cannot create customer workspaces. Sign in with a customer account instead.", ERROR_CODE_PLATFORM_OPERATOR_RESTRICTED)`.
  - `TenantService.issueContextToken(...)` → throw `TenantApiException(HttpStatus.FORBIDDEN, "Platform operator accounts cannot access customer workspaces. Sign in with a customer account instead.", ERROR_CODE_PLATFORM_OPERATOR_RESTRICTED)`.
  - `InvitationService.acceptInvitation(...)` → throw `TenantApiException(HttpStatus.FORBIDDEN, "Platform operator accounts cannot join customer workspaces.", ERROR_CODE_PLATFORM_OPERATOR_RESTRICTED)`.
  - `TenantService.listMyWorkspaces(...)` and `InvitationService.listMyInvitations(...)` → return `List.of()` immediately when `principal.superAdminEligible()` is `true` so stale dev rows never leak into an operator session.
  - **Isolation boundary:** Enforcement lives in `tenant-service` (blocking all new workspace creation, invite acceptance, and context-token minting). Downstream `invox-common-security` (`DualTokenAuthFilter`) remains intact as defense-in-depth (preventing workspace-role escalation even during the accepted ≤5-minute residual `X-Workspace-Token` TTL window). `InvitationService.declineInvitation(...)` remains permitted so an operator can cleanly decline an accidental invite.
- **Local DB Cleanup (operational, outside migrations):** Delete the legacy local dev test workspace `Test1` created earlier under the local operator test account (`operator@example.com`) so the local PostgreSQL database cleanly separates operator vs customer accounts (`customer@example.com`).

#### Frontend (`AppContext`, `AuthCallback`, `LoginPage`, `AdminPortalPage`, `AppLayout`, `RegisterPage`, `InvitePage`, `LandingPage`, `NotFoundPage`, `Sidebar`)
- **`AppContext.tsx`:**
  - `completeSignIn(...)` returns `{ workspaces, pendingInvites, identity }` where `identity` is the live `IdentityProfile` from `GET /api/v1/tenants/me` (`superAdminEligible`, `superAdminActive`).
  - When `identity.superAdminEligible === true`, skip calling `refreshWorkspaces()` and `refreshPendingInvites()` (both in `completeSignIn` and on initial mount — verify identity first, then load workspaces/invites only if `!profile.superAdminEligible`).
  - Clear `invox_admin_auto_elevate_attempted` inside **`startSignIn()`**, inside **`signOut()`**, and whenever `superAdminActive` becomes `true` (so a canceled or failed auto-elevation never suppresses future fresh logins).
- **`LoginPage.tsx`:**
  - Keep a **single** `Continue to Sign In` button (`startSignIn()`, requesting `openid profile email`). Do **not** add a second admin login button.
  - When already authenticated (`isAuthenticated && identityChecked`): if `superAdminEligible`, navigate to `/admin`; else if `currentWorkspace`, navigate to `/${currentWorkspace.slug}/dashboard`; else if `pendingInvites.length > 0`, navigate to `/invite`; else navigate to `/register`.
- **`AuthCallback.tsx`:**
  - After `completeSignIn(...)`:
    1. Clear `invox_post_login_redirect` immediately (and in `catch` / error paths).
    2. **If `identity.superAdminEligible` is `true`:**
       - If `identity.superAdminActive` is `true`: clear `invox_admin_auto_elevate_attempted` and navigate straight to `/admin`.
       - Else if `sessionStorage.getItem('invox_admin_auto_elevate_attempted') !== '1'`: set `sessionStorage.setItem('invox_admin_auto_elevate_attempted', '1')` and immediately invoke `startAdminSignIn()`.
       - Else (already attempted once this session, e.g., admin scopes denied/missing in Asgardeo): navigate to `/admin` so the user sees the manual Elevate / Diagnostic card with **zero redirect loop**.
    3. **Else (regular customer user):**
       - If `invox_pending_invite_token` is present → navigate to `/invite?token=...`.
       - Else if `workspaces.length > 0` → navigate to `/${workspaces[0].slug}/dashboard`.
       - Else if `pendingInvites.length > 0` → navigate to `/invite`.
       - Else → navigate to `/register`.
- **`AdminPortalPage.tsx`:**
  - **State 1 (unauthenticated visit to `/admin`):** Call `startSignIn()` **without** setting `invox_post_login_redirect = '/admin'`. Eligible operators automatically elevate and land straight on `/admin`; regular users who accidentally visited `/admin` flow cleanly into their workspace dashboard instead of hitting an `Access restricted` dead-end.
  - Remove **Back to Workspace** from State 5 (active Platform Operations console) and from States 2b/4 for operators (keep Sign out + theme toggle). Keep **Back to Workspace** ONLY on State 3 (`Access restricted` for signed-in non-admin users who typed `/admin` manually).
- **Route Guards (`AppLayout.tsx`, `RegisterPage.tsx`, `InvitePage.tsx`, `LandingPage.tsx`, `NotFoundPage.tsx`, `Sidebar.tsx`):**
  - `AppLayout.tsx` & `RegisterPage.tsx`: if `isAuthenticated && identityChecked && superAdminEligible`, immediately `navigate('/admin', { replace: true })` (render loading state until `identityChecked`).
  - `InvitePage.tsx`: if `isAuthenticated && identityChecked && superAdminEligible`, render a dedicated **Operator account notice** explaining that platform operators cannot join customer workspaces, with **Open Platform Admin** and **Sign out** actions (clearing any `invox_pending_invite_token`).
  - `LandingPage.tsx` & `NotFoundPage.tsx`: route authenticated `superAdminEligible` users to `/admin` (with `Open Platform Admin` button on 404).
  - `Sidebar.tsx`: remove the `Platform Admin` link from the customer workspace sidebar.

---

### 3.2 Authoritative Styled HTML Invoice Email + Durable PDF Attachment Pipeline

#### Database Migration (`notification-pdf-service`)
- Add `services/notification-pdf-service/src/main/resources/db/migration/V2__email_outbox_attachment.sql`:
  ```sql
  ALTER TABLE notification.email_outbox
      ADD COLUMN IF NOT EXISTS invoice_snapshot_json TEXT,
      ADD COLUMN IF NOT EXISTS attachment_filename VARCHAR(128);
  ```
- Update `EmailOutbox` entity, `EmailOutboxQueue`, `PostgresEmailOutboxQueue` (`SELECT_COLUMNS`, `INSERT_H2_SQL`, `INSERT_PG_SQL`, `mapRow`), and `EmailOutboxResponse` (add `boolean hasAttachment`, `String attachmentFilename`; NEVER expose `invoiceSnapshotJson` or `bodyHtml`). Keep a backward-compatible 6-arg default overload on `EmailOutboxQueue.enqueue(...)` delegating with `(null, null)`.

#### `TenantReadClient` (Role Compatibility & Fault-Tolerant Fallback)
- Confirmed in codebase: `GET /api/v1/tenants/current` uses `@PreAuthorize("hasAuthority('members:read')")`, which is granted to **all four roles** (`OWNER`, `ADMIN`, `ACCOUNTANT`, `VIEWER` — verified in `InvoxPermission.java`).
- Add `TenantReadClient` in `notification-pdf-service` using a dedicated `RestClient` configured with `invox.services.tenant-url: ${TENANT_SERVICE_URL:http://localhost:8081}` (blank in `application-test.yml` so existing tests stay isolated), strict **1s connect timeout / 2s read timeout**, forwarding `X-JWT-Assertion`, `X-Workspace-Token`, and `X-Correlation-Id`.
- Catch **all** exceptions (`RestClientException`, `4xx`, `5xx`, timeout, JSON parse failure), log a concise warning with `correlationId`, and return `Optional.empty()` so a slow or unreachable `tenant-service` NEVER blocks invoice emailing or PDF downloads.
- Use `TenantReadClient` in **both** `EmailOutboxService` and `PdfJobService` (fallback order: `TenantReadClient` authoritative name → `snapshot.getWorkspaceName()` → `"Invox"`).

#### DTO & Controller (`notification-pdf-service`)
- Confirmed permission parity: `POST /api/v1/notifications/emails/invoice-issued` uses `@PreAuthorize("hasAuthority('invoices:issue')")`, matching frontend `can('invoices:issue')` (`OWNER`, `ADMIN`, `ACCOUNTANT`).
- Update `InvoiceIssuedEmailRequest`:
  - `@NotNull(message = "invoiceId is required") UUID invoiceId` (unconditionally required — closes the `attachPdf: false` spoofing loophole!).
  - Optional `@Email @Size(max = 255) String customerEmail` (when provided, must match `snapshot.getCustomerEmail()` case-insensitively).
  - Optional `Boolean attachPdf` (defaults to `true` when `null`, or `false` to send authoritative HTML without PDF attachment).
  - Legacy fields (`invoiceNumber`, `customerName`, `currency`, `totalAmount`, `dueDate`, `notes`, `workspaceName`) remain optional on the JSON record for backward payload tolerance, while financial & customer fields are ALWAYS derived from the authoritative `InvoiceSnapshot`.
- Update `NotificationController.enqueueInvoiceIssuedEmail(...)` to pass `HttpServletRequest` headers (`X-JWT-Assertion`, `X-Workspace-Token`) and `MDC.get(CorrelationIdFilter.MDC_KEY)` to `EmailOutboxService`.

#### Unconditional Authoritative Verification & Gmail-Safe Styled HTML (`EmailOutboxService`)
- On **every** `enqueueInvoiceIssued(...)` call (regardless of `attachPdf`):
  1. Fetch `InvoiceSnapshot snapshot = invoiceReadClient.fetchInvoice(request.invoiceId(), tenantId, apimAssertion, workspaceToken, correlationId)` (enforces strict tenant ownership via `expectedTenantId` check → `404` on cross-tenant).
  2. Reject lifecycle violations: if `snapshot.getStatus()` is `"DRAFT"` or `"VOID"` (case-insensitive), throw `ConflictException("Only issued invoices can be emailed to customers")` → `409 Conflict`.
  3. **Strict Recipient Lock:** Require `snapshot.getCustomerEmail()` to be non-blank (else `IllegalArgumentException("Invoice has no customer email address on file")` → `400`). If `request.customerEmail()` is non-blank and does not equal `snapshot.getCustomerEmail().trim()` case-insensitively, throw `IllegalArgumentException("Recipient email must match the customer email on the invoice")` → `400`. Always dispatch to `snapshot.getCustomerEmail().trim()`.
  4. Resolve authoritative `workspaceName` from `TenantReadClient` (falling back to `"Invox"` — never trusting untrusted client override if `TenantReadClient` returned a name; only using `request.workspaceName()` as fallback when `tenant-url` is unconfigured/unreachable) and set `snapshot.setWorkspaceName(workspaceName)`.
  5. Derive **all** financial values (`invoiceNumber`, `customerName`, `customerAddress`, `currency`, `status`, `issueDate`, `dueDate`, `items`, `subtotal`, `discountAmount`, `taxTotal`, `totalAmount`, `amountPaid`, `balanceDue`, `notes`, `paymentInstructions`) strictly from `snapshot`.
  6. **Dynamic Header Badge & Subject:** Derive badge and subject from `snapshot.getStatus()`:
     - `SENT` → badge `INVOICE ISSUED`, subject `Invoice <num> from <workspace>`
     - `PARTIAL` → badge `INVOICE · PARTIAL`, subject `Invoice <num> (Partial Balance) from <workspace>`
     - `OVERDUE` → badge `INVOICE · OVERDUE`, subject `Overdue Invoice <num> from <workspace>`
     - `PAID` → badge `INVOICE · PAID`, subject `Payment Receipt — Invoice <num> from <workspace>`
  7. **Strict Attachment Filename Sanitization:** Sanitize `<invoiceNumber>` with strict allowlist `[^A-Za-z0-9._-]` → `<sanitized>.pdf` (fallback `invoice-<id>.pdf`, capped at 128 chars, zero CRLF/quotes/path separators).
  8. **Gmail-Safe Table-Based HTML Template:** Pure HTML `<table>` layout with inline `style="..."` attributes only (zero `var(--...)`, zero CSS Flexbox, zero CSS Grid, full `HtmlUtils.htmlEscape(...)` on every interpolated string):
     - Obsidian `#0B0B0E` brand header bar (`Invox.` + dynamic status pill + workspace name), `2px solid #FF6B00` bottom rule.
     - Bill-To & Invoice Dates two-column table.
     - Full line-items `<table>` (`Description`, `Qty`, `Unit Price`, `Tax`, `Total`) with alternating `#FAF8F4` rows.
     - Dark Obsidian `#0B0B0E` totals summary table (`Subtotal`, optional `Discount`, `Tax`, `Total`, optional `Amount Paid`, highlighted `#FF6B00` / `#FFB06B` `Balance Due`).
     - Optional Notes & Payment Instructions table callouts (`border-left: 3px solid #FF6B00`).
     - When `attachPdf` is `true`: persist `snapshotJson` + `attachmentFilename` and render attachment notice strip `PDF copy attached · <attachmentFilename>`. When `attachPdf` is `false`: persist `(null, null)` and omit attachment strip.

#### Multipart Email + PDF Attachment Dispatch (`EmailOutboxWorker`)
- Both `InvoiceSnapshot` and `InvoiceItemSnapshot` carry `@JsonIgnoreProperties(ignoreUnknown = true)` (verified in codebase).
- Inject `PdfGeneratorService` and `ObjectMapper` into `EmailOutboxWorker`.
- When `mailProperties.isEnabled()` is `true`:
  - If `email.getInvoiceSnapshotJson()` is non-blank: deserialize `InvoiceSnapshot`, render `byte[] pdfBytes = pdfGeneratorService.generateInvoicePdf(snapshot)`, build `MimeMessageHelper(message, MimeMessageHelper.MULTIPART_MODE_MIXED_RELATED, "UTF-8")`, set plain-text fallback + HTML body, and attach `helper.addAttachment(safeFilename, new ByteArrayResource(pdfBytes), MediaType.APPLICATION_PDF_VALUE)`.
  - Else: send HTML-only message as before.

#### Frontend Invoice Email Wiring (`invoxApi.ts`, `InvoiceEditor.tsx`, `InvoiceList.tsx`, `SettingsView.tsx`)
- Fix `pdfApi.sendInvoiceIssuedEmail(payload, idempotencyKey?)` to send `{ invoiceId, customerEmail, workspaceName, attachPdf }` (matching `InvoiceIssuedEmailRequest`) and return `EmailLogEntry`.
- **Auto-send on Issue (`InvoiceEditor.tsx` & `InvoiceList.tsx`):** After `invoiceApi.issue(id)` succeeds, if `issued.customerEmail` is non-empty, enqueue `pdfApi.sendInvoiceIssuedEmail({ invoiceId: issued.id, customerEmail: issued.customerEmail, workspaceName: currentWorkspace.name, attachPdf: true }, "invoice-issued:" + issued.id)` inside a non-blocking try/catch with clear success/warning toast.
- **Manual Send / Resend Email with Double-Click Guard (`InvoiceEditor.tsx` & `InvoiceList.tsx`):**
  - Track in-flight per-invoice loading state (`sendingEmail` in `InvoiceEditor`, `sendingEmailId` in `InvoiceList`) so the button is disabled until the request settles (preventing double-click duplicate emails with fresh `Idempotency-Key`s!).
  - Show on `SENT | PARTIAL | OVERDUE | PAID` invoices when `can('invoices:issue')`; disable with tooltip `"Customer has no email address"` when `customerEmail` is empty.
- **Settings → Documents & emails (`SettingsView.tsx`):**
  - Unwrap `PageResponse<PdfJob>` in `pdfApi.listDlq()`.
  - Render `SENT` email rows with green status dot (`tone="green"`) and a subtle `PDF` badge when `e.hasAttachment` is `true`.

---

### 3.3 Industry-Standard 2-Step Onboarding & Audit Bug Fixes

1. **Gate `/register` behind Account Verification (`RegisterPage.tsx`):**
   - **Unauthenticated (`!isAuthenticated`):** Render **Step 1 of 2 — Create or verify your account** (2-step progress indicator, zero editable workspace inputs, single **Continue to Sign In / Create Account** CTA calling `startSignIn()`, live 3D iMac labeled `"Step 2 preview"`).
   - **Authenticated regular user (`isAuthenticated && identityChecked && !superAdminEligible`):** Render **Step 2 of 2 — Set up your business** (or `"New workspace"` if `workspaces.length > 0`). If `pendingInvites.length > 0`, show an inline banner at top offering direct **Accept & join** so invited teammates don't create duplicate workspaces.
   - **Authenticated Super Admin:** Redirect immediately to `/admin`.
2. **Tailwind CSS v4 Width Override Fix (`UiPrimitives.tsx`):**
   - Confirmed `tailwind-merge@3.2.0` (Tailwind v4 compatible) in `frontend/package.json`.
   - Wrap class concatenation in `Button`, `Input`, `Select`, and `Textarea` with `twMerge(...)`, and verify `w-44` / `w-40` cleanly override `w-full` in the production `vite build`.
3. **Close `CommandPalette` on `Escape` (`CommandPalette.tsx`):** Add `Escape` key listener while open.
4. **Asgardeo Self-Registration Auto-Login Docs (`docs/setup-asgardeo-and-apim.md`):** Document enabling **Auto Login** in Asgardeo **Flows → Self Registration** and initiating sign-up from `/login`.
5. **Live WSO2 APIM 4.7.0 `X-JWT-Assertion` Contract Check (`DualTokenAuthFilterTest.java`):** Verify during live smoke test and update contract fixture if any live claim shape differs.

---

## 4. Verification Plan

1. **Backend Unit & Integration Tests (TDD RED → GREEN):**
   - `tenant-service` (`AdminPortalIntegrationTest`): `InvoxSuperAdmin` gets `403 PLATFORM_OPERATOR_RESTRICTED` on `POST /api/v1/tenants`, `POST /api/v1/tenants/{slug}/context-token`, and `POST /api/v1/tenants/invitations/accept`, and `[]` on `/my-workspaces` & `/invitations/me`.
   - `notification-pdf-service` (`EmailOutboxServiceTest`, `TenantReadClientTest`, `NotificationServiceIntegrationTest`):
     - Assert `400` when `invoiceId` is null, when `request.customerEmail` mismatches `snapshot.customerEmail`, or when `snapshot.customerEmail` is blank — regardless of `attachPdf`.
     - Assert `409` for `DRAFT` and `VOID` invoices regardless of `attachPdf`.
     - Assert `404` on cross-tenant `invoiceId`.
     - Assert `EmailOutboxService` and `PdfJobService` fall back cleanly when `TenantReadClient` times out or returns `500`/`403`.
     - Assert dynamic status pill/subject (`SENT`, `PARTIAL`, `OVERDUE`, `PAID`), table-based Gmail-safe HTML (zero `var(--`, zero `display:flex`, zero `display:grid`), sanitized `attachment_filename`, `EmailOutboxResponse` omitting `bodyHtml`/`invoiceSnapshotJson`, and `EmailOutboxWorker` sending a valid multipart `MimeMessage` with real `%PDF-` bytes attached when `attachPdf: true` and no attachment when `attachPdf: false`.
2. **Frontend Verification:**
   - `npm run typecheck` and `npm run build` pass with 0 errors; verify `tailwind-merge` class resolution in production build.
   - Verify auto-elevation anti-loop logic (`invox_admin_auto_elevate_attempted === '1'` routes straight to `/admin` without re-calling `startAdminSignIn()`).
3. **Full Reactor & Live Local Stack Verification:**
   - Full 8-module `.\mvnw.cmd test` + repackage + restart local microservices (`Flyway V2` runs cleanly on Postgres `invox_db.notification`), `smoke-test-gateway.ps1` 8/8 PASS.
   - Clean up legacy local `Test1` workspace in `invox_db`, then live-test both `operator@example.com` (single login button → direct `/admin`, inline `"All statuses"` dropdown, zero `Back to Workspace`) and `customer@example.com` (2-step onboarding → create workspace → issue `SENT` invoice & resend `PARTIAL`/`PAID` invoice → verify intact Obsidian/Ivory table layout and opening PDF attachment in Gmail Web/mobile).
