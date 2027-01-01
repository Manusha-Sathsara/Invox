# Invox Azure `$100` Edu Deployment Scripts

Single Resource Group (`rg-invox-demo`) deployment built for **Azure for Students (`$100` credit)** using scale-to-zero **Azure Container Apps** + **Azure Database for PostgreSQL Flexible Server (`Standard_B1ms`)** + **Vercel Free** (frontend) + **GHCR Free** (public container registry).

| Order | Script | Purpose |
| :--- | :--- | :--- |
| 1 | `setup-budget.ps1` | Configure `$20` / `$50` / `$80` email budget alerts **before** provisioning compute. |
| 2 | `deploy.ps1` | Provision `rg-invox-demo`, Postgres `B1ms` (+ firewall + 6 schemas), ACA Environment, 6 internal scale-to-zero microservices (PEMs mounted via Secret volumes), and WSO2 APIM (`1.5 vCPU / 3.0 GiB`, only `:8280` public behind ACA TLS). |
| 3 | `warmup.ps1` | Pre-demo wake-up: starts Postgres, waits for WSO2 APIM bootstrap (`401` on `/api/v1/tenants/my-workspaces`), and warms all 6 internal backend JVMs (`200` readiness). |
| 4 | `hibernate.ps1` | Near-`$0` sleep mode between demos: stops Postgres Flexible Server and verifies `minReplicas = 0` on all 7 ACA apps *(remember Azure auto-restarts stopped Postgres after 7 days)*. |
| 5 | `teardown.ps1` | Permanently deletes `rg-invox-demo` once the demo window ends. |

See [docs/azure-deployment-and-cost.md](../../docs/azure-deployment-and-cost.md) for the complete step-by-step walkthrough, cost breakdown, and GitHub OIDC setup.
