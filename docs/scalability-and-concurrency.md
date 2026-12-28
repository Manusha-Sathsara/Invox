# Invox Scalability, Concurrency & Reliability Guide

Engineering reference documenting every concurrency invariant, failure-mode guard, and scale-out trade-off built into Invox's Phase 2 microservices (`services/`). Every pattern listed here is implemented in production code and verified by offline integration and concurrency tests.

---

## 1. Concurrency Invariants & Why Each Pattern Was Chosen

### 1.1 Atomic Gap-Free Invoice Numbering (`invoice-service`)
- **Problem:** Concurrent `POST /api/v1/invoices/{id}/issue` requests for the same tenant must never collide on `invoice_number` or leave gaps when numbering fails. Using a global PostgreSQL `SEQUENCE` shares gaps across tenants and rolls forward even on aborted transactions.
- **Pattern (`InvoiceSequenceService`):**
  - Per-tenant, per-year counter table `invoice.tenant_invoice_sequences (tenant_id, seq_year, next_val)` with `UNIQUE (tenant_id, invoice_number)` on `invoice.invoices`.
  - **PostgreSQL path:** `INSERT ... ON CONFLICT (tenant_id, seq_year) DO NOTHING` followed by atomic `UPDATE ... SET next_val = next_val + 1 WHERE tenant_id = ? AND seq_year = ? RETURNING next_val - 1`. The row lock is held only inside the issuing transaction, so a rollback rolls back the increment too (gap-free per tenant/year).
  - **H2 test path:** `SELECT ... FOR UPDATE` with a JDBC `Savepoint`-guarded init retry — deliberately avoiding `Propagation.REQUIRES_NEW`, which deadlocks small HikariCP pools on cold start.
  - **Connection reuse guard:** `isPostgres()` inspects database metadata via `JdbcTemplate.execute((Connection conn) -> ...)` so Spring reuses the active transactional connection via `DataSourceUtils` instead of checking out a second pool connection.
  - **Prefix hygiene:** `invox.invoice.number-prefix` is sanitized to `[A-Z0-9]{1,12}` (default `INV`).
- **Proof:** 10 concurrent threads issuing invoices for Tenant A produce strictly gap-free `INV-2026-0001`..`INV-2026-0010`, while Tenant B independently starts at `INV-2026-0001`.

### 1.2 Optimistic Locking with `@Version` Across Mutable Aggregates
- **Entities:** `Tenant`, `Customer`, `Product`, `Invoice`, and `Payment` all carry `version BIGINT NOT NULL DEFAULT 0` mapped with JPA `@Version`.
- **Why:** B2B invoicing workflows involve low-to-medium per-record write contention (two accountants editing the same draft invoice or customer profile). Holding pessimistic DB locks across human think-time kills throughput; optimistic locking rejects stale updates cleanly with `409 Conflict` (`ProblemDetail`) via `OptimisticLockingProblemDetailAdvice`.
- **DTO enforcement:** Mutating endpoints accept optional `expectedVersion` / `version` and raise `ObjectOptimisticLockingFailureException` when mismatched so lost-update races across separate HTTP requests are caught deterministically.

### 1.3 Pessimistic `FOR UPDATE` Last-Owner Invariant & Invitation TOCTOU Refresh (`tenant-service`)
- **Problem:** Two admins or co-owners acting simultaneously (demote, suspend, remove, leave, transfer ownership) can leave a workspace with zero active `OWNER`s. Separately, reading an `Invitation` before acquiring the tenant lock risks TOCTOU races if an admin concurrently revokes or resends it.
- **Pattern (`TenantService`, `InvitationService`):**
  - Lock the parent `tenant.tenants` row with `SELECT ... FOR UPDATE` (`requireActiveTenantForUpdate`) before checking active owner count, mutating memberships, or checking duplicate pending invitations.
  - Re-verify the caller's live DB membership status and role **inside** the lock (and on `/current` reads and `currency-lock`), preventing demoted or removed users from abusing an unexpired 10-minute `X-Workspace-Token`.
  - In `acceptInvitation` / `declineInvitation`, keep a fast pre-lock email check (preventing unauthorized callers from inducing lock contention or probing lifecycle state), then call `entityManager.refresh(invitation)` **after** locking the tenant row and re-verify email and `presentedTokenHash` before asserting the invitation is actionable.
  - `SUSPENDED` members cannot be re-invited or reactivated via stale pending invites (`409 Conflict`).

### 1.4 Double-Checked `Idempotency-Key` with SHA-256 Request Hashing (`invoice-service` & `payment-service`)
- **Problem:** Mobile/browser retries and gateway timeouts cause duplicate payment POSTs. Relying on client-generated keys alone fails if a client mistakenly reuses a key for a different amount or invoice.
- **Pattern:**
  - `invoice-service` (`PaymentIdempotencyService`, `invoice.idempotency_keys`): composite PK `(tenant_id, idempotency_key)`, SHA-256 canonical request hash, row-locked `recordPayment` (`findByIdForUpdate`). Replays return the exact stored JSON/status; hash mismatches return `409 Conflict`.
  - `payment-service` (`PaymentService`, `payment.payments`): `UNIQUE (tenant_id, idempotency_key)`, length-prefixed SHA-256 `request_hash` over normalized numeric scale (`100` ≡ `100.00`), replays existing `APPLIED` (`200 OK`, zero upstream calls), handles concurrent duplicate-insert races cleanly via `resolveAfterDuplicateInsert`, and rejects mismatched payloads with `409 Conflict`.

### 1.5 `PENDING_SYNC` State Machine & Terminal `APPLIED` Guard (`payment-service`)
- **Problem:** Recording a payment spans two services (`payment-service` → `invoice-service`). Holding a DB transaction or lock open during an outbound HTTP call stalls pool connections under latency spikes; failing blindly on transient upstream errors drops payments.
- **Pattern (`PaymentPersistenceService`, `InvoicePaymentClient`):**
  - Short, isolated `@Transactional` writes around the HTTP call — **zero DB connections or row locks held over the network**.
  - **Outcomes:**
    - `2xx` → `APPLIED` (`201 Created` on first write, `200 OK` on replay/retry).
    - Fresh non-retryable `4xx` (`400`/`404`/`409`/`422`) → propagates sanitized RFC 7807 `ProblemDetail` without persisting a row.
    - `408 Request Timeout`, `429 Too Many Requests`, `5xx`, or network `IOException` → classified as `SyncResult.TransientFailure`, persisted as `PENDING_SYNC`, returns `202 Accepted`.
    - Retry hitting `401 Unauthorized` or `403 Forbidden` → leaves row in `PENDING_SYNC` untouched and propagates `401`/`403` so the caller can refresh tokens and retry.
    - Retry hitting non-auth `4xx` → commits `PENDING_SYNC → FAILED` even while throwing `UpstreamClientException`.
  - **Terminal-state guards:** `markApplied`, `markPendingSync`, and `markFailed` guard current status so concurrent retries never regress `APPLIED` (or `FAILED`) or double-increment `sync_attempts`; if another thread won the race and moved the row to `APPLIED`, `syncExistingPending` returns `200 OK` with the winning `APPLIED` row.

### 1.6 Durable PostgreSQL `SKIP LOCKED` Queues & Snapshot Decoupling (`notification-pdf-service`)
- **Problem:** PDF generation (OpenPDF 2.0.3) and SMTP delivery are slow, bursty, and fail-prone. Calling `invoice-service` later from a background worker would fail because user `X-JWT-Assertion` / `X-Workspace-Token` JWTs are short-lived and expire before retries finish.
- **Pattern (`PostgresPdfJobQueue`, `PostgresEmailOutboxQueue`, `PdfJobService`):**
  - On enqueue (`POST /api/v1/invoices/{invoiceId}/pdf/jobs`), `InvoiceReadClient` fetches the invoice synchronously (verifying upstream `tenantId` matches the caller), then stores an immutable `invoice_snapshot_json` in `notification.pdf_jobs`. Background workers render purely from that snapshot — zero dependence on user JWTs after `202 Accepted`.
  - Idempotent enqueue via `UNIQUE (tenant_id, invoice_id, invoice_version)` on `pdf_jobs` and `UNIQUE (tenant_id, idempotency_key)` on `email_outbox` (`INSERT ... ON CONFLICT DO NOTHING` on PostgreSQL; `REQUIRES_NEW` duplicate-key catch on H2).
  - Cross-tenant workers intentionally omit Hibernate `@TenantId` (overriding `invoxTenantIdentifierHibernatePropertiesCustomizer` as a no-op), while every user-facing query requires an explicit non-null, non-nil `tenantId`.
  - **Bounded worker pool:** `PdfJobWorker` and `EmailOutboxWorker` use fixed `ExecutorService` + `Semaphore` pools (`invox.pdf.worker-concurrency: 2`, `invox.mail.worker-concurrency: 2`) with graceful `@PreDestroy` shutdown.

### 1.7 Noisy-Neighbor Fairness, `locked_by` Fencing, Lease Recovery & Microsecond Truncation
- **Iterative noisy-neighbor cap (`maxPerTenant = 2`):**
  - Before claiming, `claimBatchInternal` queries `PROCESSING` counts grouped by `tenant_id` and tracks saturated tenants (`count >= maxPerTenant`, configurable via `invox.pdf.max-per-tenant` / `invox.mail.max-per-tenant`, default `2`).
  - Candidate queries run with `FOR UPDATE SKIP LOCKED` and dynamically exclude saturated tenants via `AND tenant_id NOT IN (...)` in a loop over windows of `max(maxBatch * 10, 50)` rows. Even when Tenant A floods 60+ queued jobs (exceeding the initial 50-row scan window), Tenant B still gets served on the very same claim cycle.
- **Cross-replica `maxPerTenant` trade-off (interview-ready next step):**
  - Today, on a single replica, `maxPerTenant` is exact. When scaling horizontally to 2+ replicas under PostgreSQL `READ COMMITTED`, two replicas can concurrently read `active = 1` for Tenant A and both claim a job, transiently overshooting `maxPerTenant` (e.g., 3 or 4 active instead of 2).
  - **Next step beyond 1 replica:** Wrap the claim selection in a lightweight transaction-scoped advisory lock (`SELECT pg_advisory_xact_lock(hashtext('invox_pdf_claim'))` — or per-queue key), OR move to Azure Service Bus / RabbitMQ with per-tenant concurrency control. `pg_advisory_xact_lock` serializes only the ~1–5 ms claim metadata query, **not** PDF rendering or SMTP I/O.
- **`locked_by` worker ownership fencing:**
  - Every `markReady`, `markSent`, `markFailedOrDeadLetter`, and `SELECT_ATTEMPTS_SQL` statement includes `WHERE id = ? AND status = 'PROCESSING' AND locked_by = ?`.
  - If Worker A stalls (GC pause / slow render) past `locked_until`, the lease sweeper reclaims the row and Worker B acquires it with a new `workerId`. When zombie Worker A wakes up, its `UPDATE` matches `0` rows and logs a warning instead of overwriting Worker B's state or corrupting retry counts.
- **Expired-artifact `READY -> PENDING` recovery on re-enqueue:**
  - Artifacts expire via `expires_at` (`invox.pdf.artifact-ttl-hours: 24`). On re-enqueue of a `READY` job, `PdfJobService` verifies `pdfStoragePort.load(tenantId, job.getArtifactKey())`; if the artifact is missing or expired, `pdfJobQueue.resetReadyToPending(...)` atomically resets `status = 'PENDING'`, `attempts = 0`, clears old artifact metadata, refreshes `invoice_snapshot_json`, and re-renders cleanly.
- **Lease expiration recovery + `ChronoUnit.MICROS` truncation:**
  - `reclaimExpiredLeases(now)` sweeps `PROCESSING` rows with `locked_until <= now`: returns rows with `attempts < max_attempts` to `PENDING`, and moves exhausted rows (`attempts >= max_attempts`) directly to `DEAD_LETTER`.
  - All queue timestamps (`enqueue`, `resetReadyToPending`, `claimBatchInternal`, `reclaimExpiredLeases`, `retryDeadLetterJob`) truncate `Instant.now()` to `ChronoUnit.MICROS`. Without truncation, Java nanosecond `Instant` values round up when written to PostgreSQL / H2 microsecond `TIMESTAMPTZ` columns, causing `next_run_at > claimNow` and starving immediate claims.
- **Exponential backoff + jitter + DLQ + `ETag` `304`:**
  - Failed jobs retry with bounded exponential backoff (`base-backoff-seconds: 5`, `max-backoff-seconds: 300`, `max-attempts: 3`) plus randomized jitter to avoid thundering herds.
  - Exhausted rows move to `DEAD_LETTER` and surface via `GET /api/v1/notifications/pdf-jobs/dlq` and `POST /api/v1/notifications/pdf-jobs/{jobId}/retry` (`settings:manage`).
  - Downloads return SHA-256 `ETag`, `Cache-Control: private, max-age=3600`, and `304 Not Modified` on `If-None-Match` hits to cut bandwidth and repeated DB reads.

### 1.8 Fail-Closed Multi-Tenancy & Nil-UUID Defense in Depth
- `DualTokenAuthFilter.parseTenantId()` rejects missing, non-canonical (`1-1-1-1-1`), and **nil UUID (`00000000-0000-0000-0000-000000000000`)** claims with `401 ProblemDetail`.
- `TenantIdentifierResolverImpl` uses that nil UUID strictly as a non-root (`isRoot() == false`) bootstrap sentinel until `ContextRefreshedEvent` calls `markReady()`, after which unset `TenantContext` permanently throws `IllegalStateException`.
- Database tables in `product`, `invoice`, `payment`, and `notification` backstop this with `CHECK (tenant_id <> '00000000-0000-0000-0000-000000000000')` (leaving zero possibility of sentinel-tenant persistence even if a future code path bypasses the filter).

---

## 2. Queue Trade-Off Matrix: PostgreSQL `SKIP LOCKED` vs. Dedicated Brokers

| Dimension | PostgreSQL `SKIP LOCKED` (Current) | RabbitMQ | Azure Service Bus | Apache Kafka |
|---|---|---|---|---|
| **Cost on \$100 Azure Edu Credit** | **\$0 extra** (reuses existing Postgres) | Extra VM/container RAM & ops | Low (Basic/Standard tier, pay-per-op) | Expensive (minimum cluster footprint / Event Hubs) |
| **Operational Simplicity** | **Highest** — 1 datastore, transactional outbox for free | Medium — broker HA, quorum queues, monitoring | High — managed PaaS, native DLQ | Low — partitions, consumer groups, schema registry |
| **Throughput Ceiling** | ~100–500 jobs/sec (tuned autovacuum & indexes) | 10k+ msgs/sec | Thousands of msgs/sec (session-ordered) | 100k+ events/sec (log replay) |
| **Transactional Enqueue** | **Native ACID** with domain writes | Requires outbox relay | Requires outbox relay | Requires Debezium / outbox |
| **DLQ & Delayed Retries** | Native SQL columns + sweeper | Requires DLX + TTL queues | **Built-in** (scheduled enqueue + DLQ) | Custom retry topics required |
| **Per-Tenant Fairness** | Exact on 1 replica; needs `pg_advisory_xact_lock` on N replicas | Custom queue-per-tenant or sharding | Sessions / partition keys | Partition key skew issues |
| **When to Switch** | Best default through ~10k users / moderate PDF burst | Self-hosted K8s needing rich routing & 1k+ msg/s | **Recommended Azure upgrade** with KEDA autoscaling | Only for event-sourcing / high-volume analytics streams |

### Clean Port Swap Path (`PdfJobQueue` & `PdfStoragePort`)
- **Queue swap (`PdfJobQueue` / `EmailOutboxQueue`):** Keep PostgreSQL `pdf_jobs` / `email_outbox` as the system of record for status polling, idempotency, and audit history. Swap the claiming implementation behind `PdfJobQueue` to **Azure Service Bus** (or RabbitMQ) publishing `{ jobId, tenantId }` notifications, and attach **KEDA** queue-depth autoscaling to scale `notification-pdf-service` worker pods from 1 → N cleanly.
- **Storage swap (`PdfStoragePort`):** Replace `DatabasePdfStorageAdapter` (`notification.pdf_artifacts` `BYTEA`, ideal for zero-cost local dev & early credit preservation) with an `AzureBlobPdfStorageAdapter` returning short-lived **SAS URLs** (offloading binary egress and Postgres buffer cache pressure). Controllers and workers depend strictly on `PdfStoragePort` (`store`/`load`) — zero business-logic rewrites.

---

## 3. Concrete Capacity & Upgrade Triggers

| Scale Tier | Target Load | Architecture Shape | Upgrade Triggers & Actions |
|---|---|---|---|
| **Tier 1: MVP / Portfolio** *(Current — \$100 Edu credit)* | Up to ~100 active orgs / ~1k users, <10 req/s steady | Single PostgreSQL instance (6 schemas), single replica per service, `SKIP LOCKED` queue, `BYTEA` PDF storage, in-memory `InvoiceAnalyticsService` cohort aggregation | Keep DB idle cost minimal (`hibernate.ps1`/`warmup.ps1` in Phase 5); zero extra broker/blob bills. |
| **Tier 2: Early Production** | ~10k users / hundreds of orgs, ~50–150 req/s, multi-replica pods | **PgBouncer** connection pooling (transaction mode), PostgreSQL HA + 1 read replica (for `GET` analytics/lists), **2+ replicas** per service | Trigger: claim contention or >2s PDF wait → add **`pg_advisory_xact_lock`** around `claimBatchInternal`; trigger: DB >60% buffer cache or PDFs >5 GB → swap `PdfStoragePort` to **Azure Blob Storage + SAS URLs**; trigger: `membership_ver` revocation latency matters → add **Redis** revocation push / short-TTL cache; trigger: analytics p95 >300 ms → replace in-memory aggregation in `InvoiceAnalyticsService` with indexed SQL `GROUP BY`. |
| **Tier 3: High Scale** | 100k+ users / thousands of orgs, 500+ req/s, bursty billing cycles | Dedicated DB per heavy service (`invoice`, `notification`), **Azure Service Bus + KEDA** queue-depth autoscaling for PDF/email workers, CDN-cached static SPA, multi-currency FX | Trigger: `SKIP LOCKED` autovacuum lag or >100 jobs/sec → swap `PdfJobQueue` to **Azure Service Bus**; trigger: cross-border billing demand → add immutable FX snapshot table (`exchange_rate`, `base_currency`) per issued invoice instead of single-currency workspace lock; trigger: regional latency → active-passive read replicas. |

---

## 4. 60-Second Interview Pitch

> "Invox is a multi-tenant B2B invoicing SaaS built on Java 21, Spring Boot 3.4.5, React, WSO2 APIM 4.7.0, and PostgreSQL using a **dual-token zero-trust** model on Asgardeo's free tier: APIM verifies the user's OIDC token and emits `X-JWT-Assertion`, `tenant-service` resolves DB-backed RBAC and mints a 10-minute RS256 `X-Workspace-Token`, and downstream services verify both offline, assert `sub` equality, reject client-supplied tenant headers and nil UUIDs, and enforce Hibernate 6 `@TenantId` isolation across 6 dedicated Flyway schemas.
>
> For correctness under concurrency, invoice numbering uses a per-tenant `ON CONFLICT DO NOTHING` + `UPDATE ... RETURNING` sequence (zero cross-tenant gaps), mutable aggregates use `@Version` optimistic locking, last-Owner invariants run under `SELECT ... FOR UPDATE` with post-lock `entityManager.refresh` to kill TOCTOU races, and payments pair length-prefixed SHA-256 `Idempotency-Key` hashing with a `PENDING_SYNC` state machine that never holds DB locks across HTTP calls or regresses terminal `APPLIED` rows.
>
> Async PDF rendering and email delivery use PostgreSQL `FOR UPDATE SKIP LOCKED` with immutable invoice snapshots (so expired JWTs never break retries), `maxPerTenant = 2` iterative noisy-neighbor exclusion, `locked_by` zombie-worker fencing, microsecond-truncated lease recovery, exponential backoff with jitter + DLQ, and `ETag` `304` caching. We deliberately avoided Kafka/RabbitMQ on a \$100 student budget, keeping clean `PdfJobQueue` and `PdfStoragePort` interfaces so scaling to Azure Service Bus + KEDA and Azure Blob SAS URLs—plus `pg_advisory_xact_lock` for cross-replica fairness—is a targeted adapter swap, not a rewrite."
