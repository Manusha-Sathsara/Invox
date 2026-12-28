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

## Motion System (`frontend/src/app/lib/motion.ts`)
- Single easing curve: `cubic-bezier(0.22, 1, 0.36, 1)` (`EASE_OUT_EXPO`).
- Shared durations: `150ms` hover/press, `200ms` menus/modals, `260ms` panels/drawers/route transitions, `380ms` hero/content entrance.
- `layoutId` spring indicators on sidebar navigation, dashboard range tabs (`30D`/`6M`/`12M`), invoice status filters, settings tabs, and landing preview switcher.
- GPU-only properties (`transform`, `opacity`, color/border transitions). Wrapped in `<MotionConfig reducedMotion="user">`.

## Copy & Restraint Rules
- Zero greeting headlines, zero exclamation marks, zero hype adjectives, zero fabricated customer counts.
- Short labels (`Search`, `Save draft`, `New invoice`).
- Every destructive or irreversible action requires explicit confirmation (e.g., Ownership Transfer, Delete Workspace, Remove Member).

## Brand Assets
- `frontend/public/invox.svg` — original rescued vector wordmark (`InvoxLogo.tsx` renders it in `currentColor` + subtle amber dot).
- `frontend/public/hero-visual.jpg` — editorial obsidian ledger slabs + translucent amber glass ribbon on `#FAF8F4`.
