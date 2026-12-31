# Operator Isolation, Authoritative Invoice Email + PDF & 2-Step Onboarding Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Enforce strict Super Admin operator isolation behind a single unified Sign-In button, upgrade invoice emails to unconditionally verified Gmail-safe styled HTML invoices with durable OpenPDF attachments, gate workspace creation behind verified account sign-in, and resolve all audit bugs.

**Architecture:** `tenant-service` enforces `403 PLATFORM_OPERATOR_RESTRICTED` on operator workspace creation/token-minting/invite-acceptance while the React SPA auto-elevates eligible operators via a 1-shot SSO redirect with an anti-loop guard. `notification-pdf-service` unconditionally fetches authoritative `InvoiceSnapshot` (and optional `TenantReadClient` business name with 1s/2s timeouts and safe fallback) at enqueue time, persists snapshot JSON + sanitized PDF filename via Flyway `V2`, and attaches OpenPDF bytes inside `EmailOutboxWorker`. The frontend wires auto-send on issue, double-click-guarded resend, 2-step `/register`, `twMerge` v3 fixes, and paged DLQ unwrapping.

**Tech Stack:** Java 21, Spring Boot 3.4.5, PostgreSQL 18 / H2 (tests), Flyway, OpenPDF 2.0.3, Jakarta Mail, React 18, TypeScript, Tailwind CSS v4 + `tailwind-merge` 3.2.0, Vite 6.

**Spec:** `docs/superpowers/specs/2027-01-01-operator-isolation-invoice-mail-onboarding-design.md`

## Global Constraints

- Single Sign-In button on `/login` (`openid profile email`); NEVER add a separate "Sign in as Platform Admin" button and NEVER request `invox:admin:*` scopes on initial normal customer sign-in.
- Unconditional authoritative `InvoiceSnapshot` fetch & strict recipient lock (`snapshot.customerEmail`) on every `POST /api/v1/notifications/emails/invoice-issued` call regardless of `attachPdf`; `DRAFT` and `VOID` always return `409 Conflict`.
- HTML invoice emails must use pure `<table>` layout with inline `style="..."` only — ZERO `var(--...)`, ZERO `display:flex`, ZERO `display:grid`, and `HtmlUtils.htmlEscape` on all interpolated values.
- `attachment_filename` strictly sanitized with allowlist `[^A-Za-z0-9._-]` (max 128 chars); `EmailOutboxResponse` never serializes `bodyHtml` or `invoiceSnapshotJson`.
- `TenantReadClient` uses 1s connect / 2s read timeout and catches all failures so a slow/down `tenant-service` never blocks PDF generation or email enqueue.
- Zero personal email addresses committed in tracked docs/specs/code; never echo or commit `.env` secrets.
- Windows PowerShell 5.1 shell: use `;` (not `&&`), quote `-D` args, use `services\mvnw.cmd` with `-am` for targeted module builds.

## Review Focus

- `attachPdf: false` with tampered `totalAmount` or mismatched `customerEmail` must still be rejected (`400`) or use authoritative `InvoiceSnapshot` totals (never trust client fields).
- `TenantReadClient` returning `403`, `500`, or timing out must cleanly fall back without failing `PdfJobService.enqueuePdfJob` or `EmailOutboxService.enqueueInvoiceIssued`.
- Manual **Send / Resend Email** double-click must be blocked by per-invoice in-flight state (`sendingEmail` / `sendingEmailId`) so two rapid clicks cannot enqueue duplicate resend rows.
- Auto-elevation failure or user consent cancellation on Asgardeo must NOT infinite-loop between `/callback` and Asgardeo (`invox_admin_auto_elevate_attempted` guard stops after 1 attempt, and clears on `startSignIn()` / `signOut()` / `superAdminActive === true`).
- `EmailOutboxWorker` processing a legacy row (`invoice_snapshot_json == null`) must still send HTML-only email cleanly without NPE, while a snapshot row attaches real `%PDF-` bytes.

---

### Task 1: Strict Operator Isolation in `tenant-service`

**Files:**
- Modify: `services/tenant-service/src/main/java/com/invox/tenant/service/TenantService.java`
- Modify: `services/tenant-service/src/main/java/com/invox/tenant/service/InvitationService.java`
- Test: `services/tenant-service/src/test/java/com/invox/tenant/AdminPortalIntegrationTest.java`

**Interfaces:**
- Produces: `TenantService.ERROR_CODE_PLATFORM_OPERATOR_RESTRICTED = "PLATFORM_OPERATOR_RESTRICTED"` returned with HTTP `403` on `POST /api/v1/tenants`, `POST /api/v1/tenants/{slug}/context-token`, and `POST /api/v1/tenants/invitations/accept` when `principal.superAdminEligible()` is `true`; empty list `[]` on `GET /api/v1/tenants/my-workspaces` and `GET /api/v1/tenants/invitations/me`.

- [ ] **Step 1: Write failing integration test in `AdminPortalIntegrationTest.java`**

Add `platformOperatorCannotCreateJoinOrAccessCustomerWorkspaces()` asserting:
- `POST /api/v1/tenants` with `InvoxSuperAdmin` JWT returns `403` and `$.errorCode == "PLATFORM_OPERATOR_RESTRICTED"`.
- `POST /api/v1/tenants/{slug}/context-token` with `InvoxSuperAdmin` JWT returns `403` and `$.errorCode == "PLATFORM_OPERATOR_RESTRICTED"`.
- `POST /api/v1/tenants/invitations/accept` with `InvoxSuperAdmin` JWT (even for a valid pending invitation matching operator email) returns `403` and `$.errorCode == "PLATFORM_OPERATOR_RESTRICTED"`.
- `GET /api/v1/tenants/my-workspaces` and `GET /api/v1/tenants/invitations/me` with `InvoxSuperAdmin` JWT return `200` and `[]`.
- `POST /api/v1/tenants/invitations/{id}/decline` with `InvoxSuperAdmin` JWT still returns `200` (`DECLINED`).

- [ ] **Step 2: Run test to verify RED**

Run: `Set-Location d:\dev\Invox\services; .\mvnw.cmd -pl tenant-service -am "-Dtest=AdminPortalIntegrationTest#platformOperatorCannotCreateJoinOrAccessCustomerWorkspaces" test`
Expected: FAIL (returns `201` on `POST /api/v1/tenants` instead of `403`).

- [ ] **Step 3: Implement operator guards in `TenantService.java` and `InvitationService.java`**

- In `TenantService.java`: add `public static final String ERROR_CODE_PLATFORM_OPERATOR_RESTRICTED = "PLATFORM_OPERATOR_RESTRICTED";` and guard `createWorkspace`, `issueContextToken` (`403` with errorCode), and `listMyWorkspaces` (`return List.of()`).
- In `InvitationService.java`: guard `acceptInvitation` (`403` with `TenantService.ERROR_CODE_PLATFORM_OPERATOR_RESTRICTED`) and `listMyInvitations` (`return List.of()`). Leave `declineInvitation` permitted.

- [ ] **Step 4: Run `tenant-service` test suite to verify GREEN**

Run: `Set-Location d:\dev\Invox\services; .\mvnw.cmd -pl tenant-service -am test`
Expected: PASS (0 failures, 0 errors across `invox-common-security` and `tenant-service`).

- [ ] **Step 5: Commit Task 1**

```powershell
git add services/tenant-service/src/main/java/com/invox/tenant/service/TenantService.java services/tenant-service/src/main/java/com/invox/tenant/service/InvitationService.java services/tenant-service/src/test/java/com/invox/tenant/AdminPortalIntegrationTest.java
git commit -m "feat(tenant-service): enforce strict operator isolation for platform super admins"
```

---

### Task 2: Authoritative `TenantReadClient`, Flyway `V2`, Gmail-Safe Styled HTML Invoice & PDF Attachment in `notification-pdf-service`

**Files:**
- Create: `services/notification-pdf-service/src/main/resources/db/migration/V2__email_outbox_attachment.sql`
- Create: `services/notification-pdf-service/src/main/java/com/invox/notification/service/TenantReadClient.java`
- Create: `services/notification-pdf-service/src/test/java/com/invox/notification/service/TenantReadClientTest.java`
- Modify: `services/notification-pdf-service/src/main/resources/application.yml`
- Modify: `services/notification-pdf-service/src/test/resources/application-test.yml`
- Modify: `services/notification-pdf-service/src/main/java/com/invox/notification/config/RestClientConfig.java`
- Modify: `services/notification-pdf-service/src/main/java/com/invox/notification/entity/EmailOutbox.java`
- Modify: `services/notification-pdf-service/src/main/java/com/invox/notification/dto/EmailOutboxResponse.java`
- Modify: `services/notification-pdf-service/src/main/java/com/invox/notification/dto/InvoiceIssuedEmailRequest.java`
- Modify: `services/notification-pdf-service/src/main/java/com/invox/notification/queue/EmailOutboxQueue.java`
- Modify: `services/notification-pdf-service/src/main/java/com/invox/notification/queue/PostgresEmailOutboxQueue.java`
- Modify: `services/notification-pdf-service/src/main/java/com/invox/notification/service/EmailOutboxService.java`
- Modify: `services/notification-pdf-service/src/main/java/com/invox/notification/service/EmailOutboxWorker.java`
- Modify: `services/notification-pdf-service/src/main/java/com/invox/notification/service/PdfJobService.java`
- Modify: `services/notification-pdf-service/src/main/java/com/invox/notification/controller/NotificationController.java`
- Modify: `services/notification-pdf-service/src/test/java/com/invox/notification/service/EmailOutboxServiceTest.java`
- Modify: `services/notification-pdf-service/src/test/java/com/invox/notification/NotificationServiceIntegrationTest.java`

**Interfaces:**
- Produces: `POST /api/v1/notifications/emails/invoice-issued` accepting `{ invoiceId (required), customerEmail (optional; locked to snapshot), workspaceName (fallback only), attachPdf (optional, default true) }` → `EmailOutboxResponse` (`id, idempotencyKey, invoiceId, recipientEmail, subject, status, attempts, maxAttempts, lastError, hasAttachment, attachmentFilename, createdAt, updatedAt`).

- [ ] **Step 1: Write failing unit tests in `TenantReadClientTest.java` and `EmailOutboxServiceTest.java`**

- `TenantReadClientTest`:
  - `resolvesAuthoritativeWorkspaceNameFromTenantService()`
  - `returnsEmptyGracefullyOn403Or500OrTimeoutOrBlankUrl()`
- `EmailOutboxServiceTest`:
  - `rendersGmailSafeStyledHtmlInvoiceFromAuthoritativeSnapshotAndIgnoresClientTampering()` (verifies client-tampered `totalAmount` is ignored, line items + Obsidian/Ivory/Amber tables rendered, ZERO `var(--`, `display:flex`, `display:grid`, HTML escaped, `snapshotJson` + sanitized `attachmentFilename` persisted when `attachPdf = true`).
  - `rejectsRecipientEmailMismatchAndBlankSnapshotEmailRegardlessOfAttachPdf()` (asserts `IllegalArgumentException` for both `attachPdf = true` and `attachPdf = false`).
  - `rejectsDraftAndVoidInvoicesRegardlessOfAttachPdf()` (asserts `ConflictException` for `DRAFT` and `VOID` with both `attachPdf = true` and `attachPdf = false`).
  - `derivesDynamicStatusBadgeAndSubjectForSentPartialOverduePaid()` (asserts `INVOICE ISSUED`, `INVOICE · PARTIAL`, `INVOICE · OVERDUE`, `INVOICE · PAID`).
  - `omitsAttachmentFieldsWhenAttachPdfIsFalseWhileStillUsingAuthoritativeSnapshot()`.
  - `sanitizesAttachmentFilenameAgainstHeaderInjection()`.

- [ ] **Step 2: Run unit tests to verify RED**

Run: `Set-Location d:\dev\Invox\services; .\mvnw.cmd -pl notification-pdf-service -am "-Dtest=TenantReadClientTest,EmailOutboxServiceTest" test`
Expected: FAIL (compilation/assertion errors — new classes/signatures do not exist yet).

- [ ] **Step 3: Implement Flyway `V2`, `TenantReadClient`, `EmailOutbox` schema/queue, `EmailOutboxService`, `EmailOutboxWorker`, `PdfJobService`, and `NotificationController`**

- Add `V2__email_outbox_attachment.sql` (`invoice_snapshot_json TEXT`, `attachment_filename VARCHAR(128)`).
- Add `invox.services.tenant-url: ${TENANT_SERVICE_URL:http://localhost:8081}` (`tenant-connect-timeout-ms: 1000`, `tenant-read-timeout-ms: 2000`) in `application.yml` and blank `tenant-url: ""` in `application-test.yml`.
- Implement `TenantReadClient` with dedicated `RestClient` (`@Qualifier("tenantRestClient")`), 1s connect / 2s read timeout, catching all exceptions and returning `Optional<String>`.
- Wire `TenantReadClient.resolveWorkspaceName(...)` into both `PdfJobService.enqueuePdfJob(...)` and `EmailOutboxService.enqueueInvoiceIssued(...)`.
- Update `InvoiceIssuedEmailRequest` (`@NotNull UUID invoiceId`, optional `@Email customerEmail`, optional `Boolean attachPdf`), `EmailOutbox`, `EmailOutboxQueue` (add 8-arg `enqueue` + default 6-arg overload), `PostgresEmailOutboxQueue`, and `EmailOutboxResponse` (add `boolean hasAttachment`, `String attachmentFilename`).
- Implement authoritative snapshot fetch, `DRAFT`/`VOID` `409` guard, strict recipient lock, Gmail-safe table-based HTML invoice renderer with dynamic status pill, and sanitized filename in `EmailOutboxService`.
- Update `EmailOutboxWorker` to deserialize `invoiceSnapshotJson`, render OpenPDF bytes via `PdfGeneratorService`, and attach `application/pdf` via `MimeMessageHelper(message, MULTIPART_MODE_MIXED_RELATED, "UTF-8")` alongside plain-text + HTML body (leaving legacy null-snapshot rows HTML-only).

- [ ] **Step 4: Add integration tests in `NotificationServiceIntegrationTest.java` & run full `notification-pdf-service` suite**

- Update existing `emailOutboxIsIdempotent...` test to mock `GET /api/v1/invoices/{invoiceId}` with a `SENT` `InvoiceSnapshot` matching `ap@acme.test`.
- Add `invoiceIssuedEmailAttachesGeneratedPdfRejectsCrossTenantAndRejectsMismatchOrDraft()` asserting:
  - Cross-tenant `invoiceId` returns `404`.
  - Mismatched `customerEmail` returns `400` even with `attachPdf: false`.
  - `DRAFT` invoice returns `409` even with `attachPdf: false`.
  - Valid `attachPdf: true` persists `invoice_snapshot_json` + `attachment_filename`, response has `hasAttachment: true` and omits `bodyHtml`/`invoiceSnapshotJson`, and `EmailOutboxWorker` sends a multipart `MimeMessage` with an `application/pdf` part whose bytes parse cleanly via `PdfReader`!
  - `attachPdf: false` sends HTML-only without a PDF attachment while still using authoritative snapshot totals.

Run: `Set-Location d:\dev\Invox\services; .\mvnw.cmd -pl notification-pdf-service -am test`
Expected: PASS (0 failures, 0 errors).

- [ ] **Step 5: Commit Task 2**

```powershell
git add services/notification-pdf-service
git commit -m "feat(notification-pdf-service): verify invoice snapshots, attach PDFs to emails, and resolve workspace names"
```

---

### Task 3: Unified Single-Button Auto-Elevation, Strict Operator UI Isolation & 2-Step Onboarding (`frontend`)

**Files:**
- Modify: `frontend/src/app/types.ts` (or `frontend/src/app/types/index.ts` — verify exact path)
- Modify: `frontend/src/app/context/AppContext.tsx`
- Modify: `frontend/src/app/components/AuthCallback.tsx`
- Modify: `frontend/src/app/components/LoginPage.tsx`
- Modify: `frontend/src/app/components/AdminPortalPage.tsx`
- Modify: `frontend/src/app/components/RegisterPage.tsx`
- Modify: `frontend/src/app/components/InvitePage.tsx`
- Modify: `frontend/src/app/layouts/AppLayout.tsx`
- Modify: `frontend/src/app/components/Sidebar.tsx`
- Modify: `frontend/src/app/components/LandingPage.tsx`
- Modify: `frontend/src/app/components/NotFoundPage.tsx`
- Modify: `frontend/src/app/components/CommandPalette.tsx`
- Modify: `frontend/src/app/components/UiPrimitives.tsx`
- Modify: `frontend/src/app/services/invoxApi.ts`
- Modify: `frontend/src/app/components/InvoiceEditor.tsx`
- Modify: `frontend/src/app/components/InvoiceList.tsx`
- Modify: `frontend/src/app/components/SettingsView.tsx`
- Modify: `docs/setup-asgardeo-and-apim.md`

**Interfaces:**
- Consumes: Task 1 (`403 PLATFORM_OPERATOR_RESTRICTED`, `/tenants/me`), Task 2 (`POST /api/v1/notifications/emails/invoice-issued` with `{ invoiceId, customerEmail, workspaceName, attachPdf }`, `EmailOutboxResponse.hasAttachment` & `attachmentFilename`, paged `GET /api/v1/notifications/pdf-jobs/dlq`).

- [ ] **Step 1: Update `UiPrimitives.tsx` with `twMerge` and add `Escape` close to `CommandPalette.tsx`**

- Use `twMerge` from `tailwind-merge` (v3.2.0) in `Button`, `Input`, `Select`, and `Textarea` so `w-44` / `w-40` cleanly override `w-full` in Tailwind v4.
- Add `Escape` `keydown` handler in `CommandPalette.tsx` when `commandPaletteOpen` is `true`.

- [ ] **Step 2: Implement unified single-button auto-elevation & strict operator isolation across auth & routing components**

- `AppContext.tsx`:
  - `completeSignIn` calls `refreshIdentity()` first, skips `refreshWorkspaces()`/`refreshPendingInvites()` when `profile.superAdminEligible === true`, and returns `{ workspaces, pendingInvites, identity }`.
  - Mount `useEffect` verifies identity before loading workspaces/invites (skipping both for `superAdminEligible`).
  - Clear `invox_admin_auto_elevate_attempted` in `startSignIn()`, `signOut()`, and when `superAdminActive` becomes `true`.
- `AuthCallback.tsx`:
  - If `identity?.superAdminEligible`: if `identity.superAdminActive`, clear guard and `navigate('/admin', { replace: true })`; else if `sessionStorage.getItem('invox_admin_auto_elevate_attempted') !== '1'`, set guard `'1'` and call `startAdminSignIn()` (returning immediately without navigating); else `navigate('/admin', { replace: true })` (zero loop).
  - Else (regular user): check `invox_pending_invite_token` → `/invite?token=...`, else `workspaces.length > 0` → `/${workspaces[0].slug}/dashboard`, else `pendingInvites.length > 0` → `/invite`, else → `/register`.
- `LoginPage.tsx`: keep single `Continue to Sign In` button; route authenticated `superAdminEligible` → `/admin`, `currentWorkspace` → dashboard, `pendingInvites.length > 0` → `/invite`, else `/register`.
- `AdminPortalPage.tsx`: State 1 calls `startSignIn()` (no `invox_post_login_redirect`); remove **Back to Workspace** from State 5, State 2b, and State 4 (keep only on State 3 for regular non-admin users).
- `AppLayout.tsx`, `RegisterPage.tsx`, `InvitePage.tsx`, `LandingPage.tsx`, `NotFoundPage.tsx`, `Sidebar.tsx`: enforce strict operator redirect/notice; remove `Platform Admin` link from `Sidebar.tsx`.

- [ ] **Step 3: Implement 2-step `/register` onboarding gate**

- In `RegisterPage.tsx`:
  - Unauthenticated: render **Step 1 of 2 — Create or verify your account** (2-step indicator, zero editable workspace inputs, single **Continue to Sign In / Create Account** button calling `startSignIn()`, 3D iMac preview labeled `"Step 2 preview"`).
  - Authenticated regular user: render **Step 2 of 2** workspace form + top pending invitations banner if `pendingInvites.length > 0` with direct **Accept & join** CTA.

- [ ] **Step 4: Wire authoritative invoice email + PDF attachment, double-click-guarded resend, and paged DLQ unwrap**

- `types.ts` + `invoxApi.ts`:
  - Add `hasAttachment?: boolean` and `attachmentFilename?: string | null` to `EmailLogEntry`.
  - Fix `pdfApi.sendInvoiceIssuedEmail` to send `{ invoiceId, customerEmail, workspaceName, attachPdf: true }` with optional `idempotencyKey` and return `EmailLogEntry`.
  - Fix `pdfApi.listDlq()` to unwrap `PageResponse<PdfJob>` (`Array.isArray(raw) ? raw : raw?.content ?? []`).
- `InvoiceEditor.tsx` & `InvoiceList.tsx`:
  - Auto-enqueue email + PDF (`Idempotency-Key: invoice-issued:${issued.id}`) immediately after `invoiceApi.issue(id)` succeeds when `issued.customerEmail` is present (non-blocking warning toast if enqueue fails).
  - Add **Send email** / **Resend email** action on `SENT | PARTIAL | OVERDUE | PAID` invoices when `can('invoices:issue')`, disabled when `!customerEmail` or while in-flight (`sendingEmail` / `sendingEmailId === inv.id`), using fresh `Idempotency-Key: invoice-resend:${inv.id}:${newIdempotencyKey()}`.
- `SettingsView.tsx`: render `SENT` email rows with green `StatusDot` (`tone={e.status === 'SENT' ? 'green' : statusTone(e.status)}`) and a subtle `PDF` badge when `e.hasAttachment` is `true`.
- `docs/setup-asgardeo-and-apim.md`: add Asgardeo **Flows → Self Registration → Auto Login** note so newly registered users return directly to `/callback` instead of `myaccount.asgardeo.io`.

- [ ] **Step 5: Verify TypeScript typecheck & production Vite build**

Run: `Set-Location d:\dev\Invox\frontend; npm run typecheck; if ($LASTEXITCODE -eq 0) { npm run build }`
Expected: `tsc --noEmit` exits 0; `vite build` exits 0.

- [ ] **Step 6: Commit Task 3**

```powershell
git add frontend docs/setup-asgardeo-and-apim.md
git commit -m "feat(frontend): unify operator auto-elevation, 2-step onboarding, invoice email+PDF actions, and UI fixes"
```

---

### Task 4: Full Reactor Verification, Local Stack Restart, Live DB Cleanup & Whole-Branch Review

**Files:**
- Local runtime verification (no source files unless review finds Critical/Important issues)

- [ ] **Step 1: Run full 8-module Maven test suite & package updated JARs**

Run: `Set-Location d:\dev\Invox\services; .\mvnw.cmd test`
Expected: All 8 Maven modules `BUILD SUCCESS` (0 failures, 0 errors).

- [ ] **Step 2: Stop old microservice processes, repackage JARs, clean legacy local `Test1` workspace in Postgres `invox_db`, and restart daemon**

- Stop running `Invox\services` Java processes (leaving WSO2 APIM untouched).
- Run `.\mvnw.cmd -pl tenant-service,notification-pdf-service -am -DskipTests package`.
- Remove legacy local `Test1` workspace rows from `invox_db` (local Postgres only, confirmed by user).
- Start `.\scripts\start-local-services.ps1` daemon (`Flyway V2` runs cleanly on `invox_db.notification`), wait for all 6 `/actuator/health` `200`, and run `.\scripts\smoke-test-gateway.ps1 -IncludeGateway -AllowSelfSigned` (`8/8 PASS`).

- [ ] **Step 3: Whole-branch independent review pass**

Dispatch a fresh `research` subagent (`pro`) to review the full diff of this implementation pass against the spec and `Review Focus`. Fix any Critical/Important findings with TDD RED→GREEN, ledger minors, clean up plan scratch workspace, and present the verified summary + live smoke test steps to the user.
