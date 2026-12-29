# Invox Design System

Warm-industrial financial design system uniting **Ivory Light**, **Obsidian Dark**, and **WSO2 Amber**, built with Tailwind CSS v4, `Plus Jakarta Sans`, `JetBrains Mono`, `lucide-react`, `recharts`, and `motion/react`.

## Direction (5-line Unslop Anchor)
- **Product:** Multi-tenant B2B invoicing workspace for businesses running on WSO2 identity and API infrastructure.
- **Character:** Exact, composed, warm-industrial.
- **World:** Financial ledgers, machined obsidian instruments, warm ivory paper, and WSO2 carbon-amber energy.
- **Moments:** (1) On the landing hero, a warm ivory canvas with the sculptural obsidian/amber glass ribbon render (`/hero-visual.jpg`); (2) inside the workspace, one smooth amber collection chart paired with a single matte obsidian/amber receivables summary card.
- **Signature:** 1px hairlines, tabular monospace invoice numbers (`INV-2026-0041`), live status dots, and `⌘K` keycaps.

## Color Tokens (`frontend/src/styles/theme.css`)
| Role | Ivory Light (`:root`, `.theme-light`) | Obsidian Dark (`.dark`) |
|---|---|---|
| Canvas | `#FAF8F4` | `#0B0B0C` |
| Surface | `#FFFFFF` | `#121214` |
| Raised | `#F2EFE9` | `#1A1A1D` |
| Hairline | `rgba(18,18,16,0.08)` | `rgba(244,243,239,0.08)` |
| Primary text | `#141413` | `#F4F3EF` |
| Secondary text | `#59554E` | `#A6A29B` |
| Muted text | `#767168` | `#827E78` |
| Accent (WCAG AA) | `#C84E06` (white text) | `#FF7300` (`#141413` text) |
| Positive / Negative | `#15803D` / `#B91C1C` | `#3CC481` / `#E55858` |

## Typography & Layout
- **Sans:** `Plus Jakarta Sans` (`400`, `500`, `600` rare). Sentence case everywhere; zero italics; zero `700`–`900` display weights.
- **Mono:** `JetBrains Mono` (`400`, `500`) with `font-variant-numeric: tabular-nums` on invoice IDs, currency totals, dates, and keycaps.
- **Sidebar:** Collapsible `240px` expanded / `80px` collapsed icon rail (`36px` row height, `4px` gap, `24px` section separation, hover tooltips when collapsed).
- **Icons:** `lucide-react`, `14`–`18px`, `1.5` stroke, inheriting text role color.

## Motion System (`frontend/src/styles/theme.css`, `lib/motion.ts`, `lib/gsap.ts`)
- **CSS easing tokens (`emil-design-eng`):**
  - `--ease-out: cubic-bezier(0.23, 1, 0.32, 1)` (entrances, fades, controls)
  - `--ease-in-out: cubic-bezier(0.77, 0, 0.175, 1)` (on-screen morphs)
  - `--ease-drawer: cubic-bezier(0.32, 0.72, 0, 1)` (side drawers and mobile sheets)
- **Frequency gate:**
  - **No animation:** `⌘K` Command Palette (`CommandPalette.tsx`) opens/closes instantaneously.
  - **GPU-only updates:** Progress/aging bars animate `transform: scaleX()` (`origin-left`), never `width`; buttons use CSS `:active` `scale(0.97)` (`invox-press`); sidebar collapse snaps cleanly without `width,padding` layout jitter.
  - **Asymmetric enter/exit:** Modals (`240ms` / `140ms`), drawers (`280ms` / `200ms`), dropdowns (`180ms` / `140ms` with trigger-anchored `transform-origin`).
  - **Data restraint:** Pointer tilt (`.invox-tilt-card`) and scroll choreography run **exclusively** on the public landing page (`/`), never inside authenticated workspace charts.
- **Scroll choreography (`gsap` + `@gsap/react`):** Registered once in `frontend/src/app/lib/gsap.ts`. Every `ScrollTrigger` runs inside `useGSAP(..., { scope })` and `gsap.matchMedia()` so pinning/scrubbing disables automatically on mobile (`<1024px`) and `prefers-reduced-motion: reduce`.
  - Band 1 (`#top`): Hero entrance once on load + scroll-linked tenant plate separation (`HeroLedger3D.tsx`).
  - Band 2 (`#preview`): CSS 3D perspective flatten (`rotateX: 10deg -> 0deg`) + pointer-fine specular Receivables card.
  - Band 3 (`#architecture`): Pinned obsidian `01 / 02 / 03` request-lifecycle walkthrough (dual-token auth → 6 PostgreSQL schemas → `SKIP LOCKED` PDF queue).
- **3D fallback contract (`HeroLedger3D.tsx`):** Built with raw `three` (React `18.3.1` safe — avoids `@json-render/react-three-fiber`'s React 19 + Zod 4 peer requirement). Dynamically imported only on desktop (`>=1024px`), WebGL2-capable, no-reduced-motion browsers; pauses offscreen/hidden tab, disposes all GPU resources, handles `webglcontextlost` and render errors, and shows `/hero-visual.jpg` immediately as fallback.
- Wrapped in `<MotionConfig reducedMotion="user">` plus CSS `@media (prefers-reduced-motion: reduce)` and `@media (hover: hover) and (pointer: fine)` gates.

## Copy & Restraint Rules
- Zero greeting headlines, zero exclamation marks, zero hype adjectives, zero fabricated customer counts.
- Short labels (`Search`, `Save draft`, `New invoice`).
- Every destructive or irreversible action requires explicit confirmation (e.g., Ownership Transfer, Delete Workspace, Remove Member).

## Brand Assets
- `frontend/public/invox.svg` — original rescued vector wordmark (`InvoxLogo.tsx` renders it in `currentColor` + subtle amber dot).
- `frontend/public/hero-visual.jpg` — editorial obsidian ledger slabs + translucent amber glass ribbon on `#FAF8F4`.
