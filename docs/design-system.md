# Invox Design System (v3)

Atmospheric **Obsidian Dark (`#070709` / `#08080A`)**, **Archival Ivory (`#F7F5F0`)**, and **WSO2 Burnt Amber (`#FF6B00` / `#C84E06`)** design system built with Tailwind CSS v4, `Plus Jakarta Sans`, `Instrument Serif` (italic display accent), `JetBrains Mono`, `lucide-react`, `recharts`, `motion/react`, `gsap` (`@gsap/react` + `ScrollTrigger`), and a lightweight GLSL fragment shader (`three`).

## Visual Direction
- **Product:** Multi-tenant B2B invoicing platform for businesses (plain customer-first language site-wide; quiet `Powered by WSO2` enterprise trust mark).
- **Character:** Atmospheric, architectural, warm-industrial.
- **Polarity Rhythm:** Obsidian Hero with breathing volumetric burnt-amber eclipse → Archival Ivory editorial interlude with electric curved connectors → Obsidian kinetic `Invox Core` hub with 6 animated electrical traces and solid-amber stepped highlight → Obsidian hover-spotlight bento → Breathing solar-amber closing horizon.
- **Default Workspace Theme:** Obsidian Dark (`#08080A` canvas, `#111114` rim-lit cards) with one-click Archival Ivory Light toggle across all views.

## Color Tokens (`frontend/src/styles/theme.css`)
| Role | Obsidian Dark (`.dark`, default) | Archival Ivory (`:root`, `.theme-light`) |
|---|---|---|
| Canvas | `#08080A` (`#070709` landing) | `#F7F5F0` |
| Surface | `#111114` | `#FFFFFF` |
| Raised | `#19191F` | `#EFEAE1` |
| Hairline | `rgba(255,255,255,0.08)` | `rgba(20,20,19,0.08)` |
| Primary / Secondary / Muted Text | `#F5F4F0` / `#A19D96` / `#726E68` | `#141413` / `#59554E` / `#78736A` |
| Accent (WCAG AA) | `#FF6B00` (`#09090B` ink) | `#C84E06` (`#FFFFFF` ink) |
| Positive / Negative | `#3CC481` / `#E55858` | `#15803D` / `#B91C1C` |

## Typography
- **Interface & Display Sans:** `Plus Jakarta Sans` (`400`, `500`, `600`). Sentence case; tight display tracking (`-0.03em` to `-0.035em`).
- **Editorial Contrast Serif:** `Instrument Serif` (italic `400`, `.font-editorial-serif`) reserved strictly for landing/login focal phrases and the `404` display numeral.
- **Financial & Technical Mono:** `JetBrains Mono` (`tabular-nums`) for invoice IDs (`INV-2026-0041`), currency totals, percentages, and `⌘K` keycaps.

## Living Lighting & Motion Architecture
- **`AmbientBackdrop.tsx` (Every Screen):** Mounted across Landing (Obsidian & Ivory bands), Auth, Onboarding, Invite, Callback, 404, and `AppLayout` (`intensity="expressive"` on public/auth/404; whisper-quiet `intensity="subtle"` behind opaque cards inside workspace screens). Combines a scroll-drifting `64px` hairline grid + `+` ticks, spring-damped cursor-illuminated amber grid mask (`pointer: fine` only), async breathing warm light washes, and sweeping hairline contour arcs.
- **`HeroEclipseShader.tsx`:** Custom GLSL WebGL fragment shader rendering a breathing volumetric burnt-amber solar eclipse (convection drift, pointer refraction, scroll bloom) backed by an instant pure-CSS breathing eclipse fallback.
- **`ElectricTrace.tsx`:** Normalized `pathLength="100"` SVG wire network synchronizing tapered burnt-amber light streams with `<animateMotion>` plasma orbs gliding seamlessly from `Invox Core` to target nodes with zero loop jumps.
- **`IMacMockup3D.tsx`:** 3D Space-Black aluminum iMac studio display mockup on `/register` with subtle spring pointer tilt, diagonal screen glass reflection, Invox mini-chrome, and keystroke-reactive live invoice preview inside the display.
- **Landing Showcase Completeness:** 7 orchestrated bands — Hero + Eclipse, Archival Ivory editorial cards, Obsidian `Invox Core` + liquid `layoutId` spring stepped cards, Business Bento, 3-tier Monthly/Annual `PricingBand`, split `FaqBand` accordion, and enterprise multi-column `CompanyFooter`.
- **`SpotlightCard.tsx` & `.invox-card-rim`:** `1px` top-edge specular sheen + pointer-tracked radial warm spotlight on KPI, bento, auth, and onboarding cards.
- **Motion Curves (`theme.css` & `lib/motion.ts`):** `--ease-out: cubic-bezier(0.23, 1, 0.32, 1)`, `--ease-in-out: cubic-bezier(0.77, 0, 0.175, 1)`, `--ease-drawer: cubic-bezier(0.32, 0.72, 0, 1)`. Instant `⌘K` Command Palette (`0ms`), GPU `scaleX()` progress/aging bars, and full `@media (prefers-reduced-motion: reduce)` fallbacks.

## Screen Inventory (14 Views)
- **Public & Entry:** `/` (`LandingPage`), `/login` (split-screen SSO + breathing eclipse), `/register` (live invoice preview onboarding), `/callback` (3-step business handoff), `/invite` (team invitation welcome), `/404` & `*` (eclipse-backlit `NotFoundPage`), plus workspace cold-start recovery state inside `AppLayout`.
- **Workspace:** `/:tenant/dashboard`, `/:tenant/invoices`, `/:tenant/invoices/new`, `/:tenant/invoices/:id`, `/:tenant/customers`, `/:tenant/products`, `/:tenant/settings` (5 plain-language tabs: `Business profile`, `Team & roles`, `Activity log`, `Documents & emails`, `Appearance`), and `⌘K` Command Palette.
