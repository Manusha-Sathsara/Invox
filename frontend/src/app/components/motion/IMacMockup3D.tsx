import { useRef, type PointerEvent as ReactPointerEvent } from 'react'
import { LayoutDashboard, FileText, Users, Package } from 'lucide-react'
import { formatMoney, initialsOf } from '../../lib/format'
import { gsap } from '../../lib/gsap'

interface IMacMockup3DProps {
  companyName: string
  slug: string
  currency: string
  invoicePrefix: string
  taxRate: number
}

/**
 * Studio-grade 3D Space-Black iMac hardware mockup displaying a live keystroke-reactive
 * Invox workspace & invoice document right inside the 16:10 glass display.
 * Uses GPU 3D perspective + smooth pointer tilt (desktop pointer: fine only).
 */
export function IMacMockup3D({
  companyName,
  slug,
  currency,
  invoicePrefix,
  taxRate,
}: IMacMockup3DProps) {
  const stageRef = useRef<HTMLDivElement | null>(null)

  const line1 = 5500
  const line2 = 3000
  const subtotal = line1 + line2
  const taxAmount = Math.round(subtotal * (taxRate / 100) * 100) / 100
  const total = subtotal + taxAmount

  const handleMove = (e: ReactPointerEvent<HTMLDivElement>) => {
    const el = stageRef.current
    if (!el) return
    if (
      !window.matchMedia('(hover: hover) and (pointer: fine)').matches ||
      window.matchMedia('(prefers-reduced-motion: reduce)').matches
    ) {
      return
    }
    const rect = el.getBoundingClientRect()
    const px = (e.clientX - rect.left) / rect.width - 0.5
    const py = (e.clientY - rect.top) / rect.height - 0.5
    gsap.to(el, {
      rotateY: -5 + px * 11,
      rotateX: 2.5 - py * 8,
      duration: 0.35,
      ease: 'power2.out',
      overwrite: 'auto',
    })
  }

  const handleLeave = () => {
    const el = stageRef.current
    if (!el) return
    gsap.to(el, {
      rotateY: -5,
      rotateX: 2.5,
      duration: 0.55,
      ease: 'power3.out',
      overwrite: 'auto',
    })
  }

  return (
    <div
      className="relative w-full max-w-[560px] mx-auto"
      style={{ perspective: '1600px' }}
      onPointerMove={handleMove}
      onPointerLeave={handleLeave}
    >
      <div
        ref={stageRef}
        className="relative will-change-transform"
        style={{
          transformStyle: 'preserve-3d',
          transform: 'rotateY(-5deg) rotateX(2.5deg)',
        }}
      >
        {/* Anodized Space-Black Aluminum iMac Chassis */}
        <div
          className="relative rounded-[20px] p-[2px] shadow-[0_42px_95px_rgba(0,0,0,0.75),0_0_48px_rgba(255,107,0,0.16)]"
          style={{
            background:
              'linear-gradient(150deg, rgba(255,255,255,0.28) 0%, rgba(255,255,255,0.06) 35%, rgba(255,107,0,0.24) 72%, rgba(255,255,255,0.14) 100%)',
          }}
        >
          <div className="rounded-[18.5px] bg-[#0B0B0E] overflow-hidden">
            {/* Glossy dark bezel with micro FaceTime camera dot */}
            <div className="relative p-3 sm:p-3.5 pb-2.5 bg-[#09090C]">
              <span
                aria-hidden="true"
                className="block w-1.5 h-1.5 rounded-full bg-[#1F2128] ring-1 ring-white/10 mx-auto mb-2"
              />

              {/* Live 16:10 Retina Display Screen */}
              <div className="relative rounded-[10px] border border-white/[0.1] bg-[#0A0A0D] overflow-hidden">
                {/* Subtle studio glass diagonal reflection sheen */}
                <div
                  aria-hidden="true"
                  className="pointer-events-none absolute inset-0 z-20"
                  style={{
                    background:
                      'linear-gradient(122deg, rgba(255,255,255,0.06) 0%, rgba(255,255,255,0.015) 36%, transparent 48%)',
                  }}
                />

                {/* macOS-style minimal window header inside display */}
                <div className="h-7 px-3 border-b border-white/[0.07] bg-[#101014] flex items-center justify-between">
                  <div className="flex items-center gap-1.5">
                    <span className="w-2 h-2 rounded-full bg-white/15" />
                    <span className="w-2 h-2 rounded-full bg-white/15" />
                    <span className="w-2 h-2 rounded-full bg-white/15" />
                  </div>
                  <span className="font-mono-tabular text-[10px] text-[#8C8780] truncate max-w-[220px]">
                    invox.app/{slug}
                  </span>
                  <span className="font-mono-tabular text-[9px] px-1.5 py-0.5 rounded bg-[#FF6B00]/15 text-[#FFB06B]">
                    {currency}
                  </span>
                </div>

                {/* Inside Screen: Mini Sidebar + Live Branded Invoice Preview */}
                <div className="flex min-h-[290px] sm:min-h-[310px]">
                  {/* Mini dark sidebar */}
                  <div className="w-10 border-r border-white/[0.06] bg-[#0E0E11] py-3 flex flex-col items-center gap-2.5 shrink-0">
                    <span className="w-5 h-5 rounded-[5px] bg-[#FF6B00]/20 text-[#FF6B00] font-mono-tabular text-[9px] font-medium flex items-center justify-center">
                      {initialsOf(companyName)}
                    </span>
                    {[LayoutDashboard, FileText, Users, Package].map((Icon, idx) => (
                      <span
                        key={idx}
                        className={`w-6 h-6 rounded-[6px] flex items-center justify-center ${
                          idx === 1
                            ? 'bg-white/[0.08] text-[#FF6B00]'
                            : 'text-[#6E6A64]'
                        }`}
                      >
                        <Icon size={12} strokeWidth={1.6} />
                      </span>
                    ))}
                  </div>

                  {/* Live Document Canvas */}
                  <div className="flex-1 p-4 sm:p-5 bg-[#0A0A0D] relative">
                    <div
                      aria-hidden="true"
                      className="pointer-events-none absolute top-0 right-0 w-44 h-44 rounded-full opacity-55"
                      style={{
                        background:
                          'radial-gradient(circle at 85% 15%, rgba(255,107,0,0.22), transparent 65%)',
                      }}
                    />

                    <div className="relative z-10 rounded-[12px] border border-white/[0.1] bg-[#121216]/95 p-4 sm:p-5 space-y-4">
                      {/* Business identity header */}
                      <div className="flex items-start justify-between gap-2 pb-3 border-b border-white/[0.08]">
                        <div className="min-w-0">
                          <p className="text-[14px] sm:text-[15px] font-medium text-[#F5F4F0] truncate">
                            {companyName}
                          </p>
                          <p className="font-mono-tabular text-[10px] text-[#8C8780] mt-0.5 truncate">
                            {invoicePrefix}-2026-0001
                          </p>
                        </div>
                        <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full bg-[#3CC481]/12 text-[#3CC481] text-[10px] font-medium shrink-0">
                          <span className="w-1.5 h-1.5 rounded-full bg-[#3CC481]" />
                          Ready
                        </span>
                      </div>

                      {/* Line items */}
                      <div className="space-y-2 text-[11px] sm:text-[12px]">
                        <div className="flex items-center justify-between text-[#D8D4CE]">
                          <span>Brand Strategy &amp; Direction</span>
                          <span className="font-mono-tabular">{formatMoney(line1, currency)}</span>
                        </div>
                        <div className="flex items-center justify-between text-[#D8D4CE]">
                          <span>Product Implementation</span>
                          <span className="font-mono-tabular">{formatMoney(line2, currency)}</span>
                        </div>
                      </div>

                      {/* Live computed totals */}
                      <div className="pt-3 border-t border-white/[0.08] space-y-1 text-[11px]">
                        <div className="flex items-center justify-between text-[#8C8780]">
                          <span>Subtotal</span>
                          <span className="font-mono-tabular">{formatMoney(subtotal, currency)}</span>
                        </div>
                        <div className="flex items-center justify-between text-[#8C8780]">
                          <span>Tax ({taxRate}%)</span>
                          <span className="font-mono-tabular">{formatMoney(taxAmount, currency)}</span>
                        </div>
                        <div className="flex items-center justify-between pt-1.5 text-[14px] sm:text-[15px] font-medium text-[#F5F4F0]">
                          <span>Total due</span>
                          <span className="font-mono-tabular text-[#FF6B00]">
                            {formatMoney(total, currency)}
                          </span>
                        </div>
                      </div>
                    </div>
                  </div>
                </div>
              </div>
            </div>

            {/* Brushed Space-Black Aluminum iMac Chin */}
            <div
              className="h-9 sm:h-10 flex items-center justify-center border-t border-white/[0.06]"
              style={{
                background:
                  'linear-gradient(180deg, #1B1B20 0%, #141418 55%, #0F0F12 100%)',
              }}
            >
              <span className="inline-flex items-center gap-1 text-[11px] font-medium tracking-[-0.02em] text-white/55 select-none">
                Invox
                <span className="w-1 h-1 rounded-full bg-[#FF6B00] translate-y-[2px]" />
              </span>
            </div>
          </div>
        </div>

        {/* Precision Tapered Anodized Stand Neck */}
        <div className="relative mx-auto w-[108px] sm:w-[120px] h-[54px] sm:h-[62px] -mt-[1px]">
          <div
            className="w-full h-full"
            style={{
              clipPath: 'polygon(14% 0%, 86% 0%, 100% 100%, 0% 100%)',
              background:
                'linear-gradient(180deg, #0D0D10 0%, #24242B 28%, #1A1A20 75%, #2B2B33 100%)',
            }}
          />
        </div>

        {/* Machined Aluminum Base Foot Plate */}
        <div
          className="relative mx-auto w-[186px] sm:w-[208px] h-[9px] rounded-full -mt-[2px] border-t border-white/20 shadow-[0_14px_30px_rgba(0,0,0,0.85)]"
          style={{
            background:
              'linear-gradient(90deg, #141418 0%, #2E2E36 30%, #3A3A44 50%, #2E2E36 70%, #141418 100%)',
          }}
        />
      </div>

      {/* Grounded desk shadow beneath iMac foot */}
      <div
        aria-hidden="true"
        className="pointer-events-none mx-auto mt-3 w-[68%] h-5 rounded-full blur-[12px]"
        style={{
          background:
            'radial-gradient(ellipse at center, rgba(0,0,0,0.85) 0%, rgba(255,107,0,0.12) 55%, transparent 80%)',
        }}
      />
    </div>
  )
}
