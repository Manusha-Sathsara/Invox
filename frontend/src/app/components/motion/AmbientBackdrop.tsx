import { useEffect, useId, useRef } from 'react'

interface AmbientBackdropProps {
  /** Force dark/light polarity (e.g. Landing Ivory band vs Obsidian band) or follow CSS theme. */
  polarity?: 'dark' | 'light'
  /** 'expressive' for marketing/auth/404 screens; 'subtle' for authenticated workspace canvases. */
  intensity?: 'expressive' | 'subtle'
  /** Optional custom scroll container (e.g. AppLayout <main>); defaults to window scroll. */
  scrollContainer?: HTMLElement | null
  className?: string
}

/**
 * Site-wide living architectural backdrop so no dark or ivory screen ever feels flat or dead.
 * Combines:
 *  1) Hairline 64px ledger grid + precision '+' intersection ticks drifting subtly with scroll
 *  2) Spring-damped cursor-illuminated burnt-amber grid mask & whisper aura (pointer: fine only)
 *  3) Async breathing off-axis warm washes + sweeping architectural contour arcs
 * Pure GPU compositing; auto-pauses when cursor rests, tab hides, or reduced-motion is enabled.
 */
export function AmbientBackdrop({
  polarity = 'dark',
  intensity = 'expressive',
  scrollContainer = null,
  className = '',
}: AmbientBackdropProps) {
  const uid = useId().replace(/:/g, '')
  const rootRef = useRef<HTMLDivElement | null>(null)
  const gridLayerRef = useRef<HTMLDivElement | null>(null)
  const cursorGridRef = useRef<HTMLDivElement | null>(null)
  const cursorAuraRef = useRef<HTMLDivElement | null>(null)
  const contourRef = useRef<SVGSVGElement | null>(null)

  useEffect(() => {
    const root = rootRef.current
    if (!root) return

    const reduced = window.matchMedia('(prefers-reduced-motion: reduce)').matches
    const finePointer = window.matchMedia('(hover: hover) and (pointer: fine)').matches

    // Spring-damped cursor light state (no React re-renders)
    let targetX = -999
    let targetY = -999
    let curX = -999
    let curY = -999
    let curAlpha = 0
    let targetAlpha = 0
    let rafId = 0
    let running = false

    const renderFrame = () => {
      rafId = 0
      if (document.hidden) {
        running = false
        return
      }
      curX += (targetX - curX) * 0.13
      curY += (targetY - curY) * 0.13
      curAlpha += (targetAlpha - curAlpha) * 0.1

      const px = `${curX.toFixed(1)}px`
      const py = `${curY.toFixed(1)}px`
      const radius = intensity === 'expressive' ? '440px' : '380px'

      if (cursorGridRef.current) {
        const mask = `radial-gradient(${radius} circle at ${px} ${py}, rgba(0,0,0,1) 0%, rgba(0,0,0,0.45) 42%, transparent 72%)`
        cursorGridRef.current.style.webkitMaskImage = mask
        cursorGridRef.current.style.maskImage = mask
        cursorGridRef.current.style.opacity = curAlpha.toFixed(3)
      }
      if (cursorAuraRef.current) {
        cursorAuraRef.current.style.transform = `translate3d(${curX - 240}px, ${curY - 240}px, 0)`
        cursorAuraRef.current.style.opacity = curAlpha.toFixed(3)
      }

      const settled =
        Math.abs(targetX - curX) < 0.35 &&
        Math.abs(targetY - curY) < 0.35 &&
        Math.abs(targetAlpha - curAlpha) < 0.005

      if (!settled) {
        rafId = requestAnimationFrame(renderFrame)
      } else {
        running = false
      }
    }

    const wake = () => {
      if (!running && !reduced && finePointer) {
        running = true
        rafId = requestAnimationFrame(renderFrame)
      }
    }

    const onPointerMove = (e: PointerEvent) => {
      if (reduced || !finePointer) return
      const rect = root.getBoundingClientRect()
      const inside =
        e.clientX >= rect.left - 180 &&
        e.clientX <= rect.right + 180 &&
        e.clientY >= rect.top - 180 &&
        e.clientY <= rect.bottom + 180
      if (!inside) {
        targetAlpha = 0
        wake()
        return
      }
      const nextX = e.clientX - rect.left
      const nextY = e.clientY - rect.top
      if (curX < -500) {
        curX = nextX
        curY = nextY
      }
      targetX = nextX
      targetY = nextY
      targetAlpha = 1
      wake()
    }

    const onPointerLeave = () => {
      targetAlpha = 0
      wake()
    }

    // Lightweight rAF-throttled scroll parallax drift for grid & contour lines
    let scrollTicking = false
    const syncScroll = () => {
      scrollTicking = false
      if (reduced) return
      const rawScroll = scrollContainer ? scrollContainer.scrollTop : window.scrollY
      const offset = ((rawScroll * 0.14) % 64).toFixed(2)
      const contourShift = Math.min(48, rawScroll * 0.035).toFixed(2)
      if (gridLayerRef.current) {
        gridLayerRef.current.style.transform = `translate3d(0, -${offset}px, 0)`
      }
      if (contourRef.current) {
        contourRef.current.style.transform = `translate3d(0, -${contourShift}px, 0)`
      }
    }
    const onScroll = () => {
      if (!scrollTicking) {
        scrollTicking = true
        requestAnimationFrame(syncScroll)
      }
    }

    if (finePointer && !reduced) {
      window.addEventListener('pointermove', onPointerMove, { passive: true })
      document.addEventListener('pointerleave', onPointerLeave)
    }
    const targetEl = scrollContainer || window
    if (!reduced) {
      targetEl.addEventListener('scroll', onScroll, { passive: true })
    }

    return () => {
      cancelAnimationFrame(rafId)
      window.removeEventListener('pointermove', onPointerMove)
      document.removeEventListener('pointerleave', onPointerLeave)
      targetEl.removeEventListener('scroll', onScroll)
    }
  }, [intensity, scrollContainer])

  const isDark = polarity === 'dark'
  const baseLine = isDark
    ? intensity === 'expressive'
      ? 'rgba(255,255,255,0.042)'
      : 'rgba(255,255,255,0.026)'
    : intensity === 'expressive'
      ? 'rgba(20,20,19,0.05)'
      : 'rgba(20,20,19,0.03)'
  const tickColor = isDark
    ? intensity === 'expressive'
      ? 'rgba(255,255,255,0.13)'
      : 'rgba(255,255,255,0.07)'
    : intensity === 'expressive'
      ? 'rgba(20,20,19,0.14)'
      : 'rgba(20,20,19,0.075)'

  const amberLine = isDark
    ? intensity === 'expressive'
      ? 'rgba(255,107,0,0.34)'
      : 'rgba(255,107,0,0.2)'
    : intensity === 'expressive'
      ? 'rgba(200,78,6,0.24)'
      : 'rgba(200,78,6,0.14)'
  const amberTick = isDark ? 'rgba(255,152,64,0.65)' : 'rgba(200,78,6,0.45)'

  const washA = isDark
    ? intensity === 'expressive'
      ? 'radial-gradient(circle, rgba(255,107,0,0.11) 0%, rgba(200,78,6,0.03) 45%, transparent 72%)'
      : 'radial-gradient(circle, rgba(255,107,0,0.065) 0%, rgba(200,78,6,0.015) 45%, transparent 72%)'
    : intensity === 'expressive'
      ? 'radial-gradient(circle, rgba(255,115,0,0.085) 0%, rgba(200,78,6,0.025) 45%, transparent 72%)'
      : 'radial-gradient(circle, rgba(200,78,6,0.05) 0%, rgba(200,78,6,0.015) 45%, transparent 72%)'

  const washB = isDark
    ? intensity === 'expressive'
      ? 'radial-gradient(circle, rgba(210,165,120,0.07) 0%, transparent 68%)'
      : 'radial-gradient(circle, rgba(210,165,120,0.04) 0%, transparent 68%)'
    : intensity === 'expressive'
      ? 'radial-gradient(circle, rgba(180,140,95,0.09) 0%, transparent 68%)'
      : 'radial-gradient(circle, rgba(180,140,95,0.055) 0%, transparent 68%)'

  const auraBg = isDark
    ? intensity === 'expressive'
      ? 'radial-gradient(circle, rgba(255,107,0,0.11) 0%, rgba(255,107,0,0.02) 44%, transparent 70%)'
      : 'radial-gradient(circle, rgba(255,107,0,0.065) 0%, transparent 68%)'
    : intensity === 'expressive'
      ? 'radial-gradient(circle, rgba(200,78,6,0.085) 0%, rgba(200,78,6,0.02) 44%, transparent 70%)'
      : 'radial-gradient(circle, rgba(200,78,6,0.05) 0%, transparent 68%)'

  const contourStroke = isDark
    ? intensity === 'expressive'
      ? 'rgba(255,255,255,0.055)'
      : 'rgba(255,255,255,0.03)'
    : intensity === 'expressive'
      ? 'rgba(20,20,19,0.065)'
      : 'rgba(20,20,19,0.035)'

  return (
    <div
      ref={rootRef}
      aria-hidden="true"
      className={`pointer-events-none absolute inset-0 overflow-hidden select-none ${className}`}
    >
      {/* Layer 1: Scroll-drifting architectural 64px hairline grid + precision '+' ticks */}
      <div
        ref={gridLayerRef}
        className="absolute -top-16 inset-x-0 -bottom-16 will-change-transform"
      >
        <svg className="w-full h-full" xmlns="http://www.w3.org/2000/svg">
          <defs>
            <pattern
              id={`invox-grid-${uid}`}
              width="64"
              height="64"
              patternUnits="userSpaceOnUse"
            >
              <path
                d="M 64 0 L 0 0 0 64"
                fill="none"
                stroke={baseLine}
                strokeWidth="1"
              />
              <path
                d="M 64 -3 L 64 3 M 61 0 L 67 0"
                fill="none"
                stroke={tickColor}
                strokeWidth="1"
              />
            </pattern>
          </defs>
          <rect width="100%" height="100%" fill={`url(#invox-grid-${uid})`} />
        </svg>
      </div>

      {/* Layer 2: Cursor-illuminated burnt-amber grid overlay (masked radially around mouse) */}
      <div
        ref={cursorGridRef}
        className="absolute inset-0 opacity-0 will-change-[opacity]"
      >
        <svg className="w-full h-full" xmlns="http://www.w3.org/2000/svg">
          <defs>
            <pattern
              id={`invox-amber-grid-${uid}`}
              width="64"
              height="64"
              patternUnits="userSpaceOnUse"
            >
              <path
                d="M 64 0 L 0 0 0 64"
                fill="none"
                stroke={amberLine}
                strokeWidth="1"
              />
              <path
                d="M 64 -3.5 L 64 3.5 M 60.5 0 L 67.5 0"
                fill="none"
                stroke={amberTick}
                strokeWidth="1.2"
              />
            </pattern>
          </defs>
          <rect width="100%" height="100%" fill={`url(#invox-amber-grid-${uid})`} />
        </svg>
      </div>

      {/* Cursor soft ambient halo */}
      <div
        ref={cursorAuraRef}
        className="absolute top-0 left-0 w-[480px] h-[480px] rounded-full opacity-0 will-change-transform"
        style={{ background: auraBg }}
      />

      {/* Layer 3: Async breathing ambient washes */}
      <div
        className="invox-animate-breathe-a absolute -top-28 -right-24 w-[620px] h-[620px] rounded-full"
        style={{ background: washA }}
      />
      <div
        className="invox-animate-breathe-b absolute -bottom-32 -left-24 w-[560px] h-[560px] rounded-full"
        style={{ background: washB }}
      />

      {/* Sweeping architectural contour arcs with occasional subtle warm glints */}
      <svg
        ref={contourRef}
        className="absolute inset-0 w-full h-full will-change-transform"
        viewBox="0 0 1440 900"
        preserveAspectRatio="none"
        fill="none"
      >
        <path
          d="M -60 220 C 340 80, 740 380, 1500 140"
          stroke={contourStroke}
          strokeWidth="1"
        />
        <path
          d="M -60 720 C 420 560, 960 820, 1500 580"
          stroke={contourStroke}
          strokeWidth="1"
        />
        {intensity === 'expressive' && (
          <>
            <path
              d="M -60 220 C 340 80, 740 380, 1500 140"
              stroke={isDark ? '#FF6B00' : '#C84E06'}
              strokeWidth="1.25"
              strokeOpacity={isDark ? 0.42 : 0.28}
              strokeLinecap="round"
              strokeDasharray="110 1500"
              className="invox-contour-pulse"
              style={{ ['--glint-dur' as any]: '10.5s', ['--glint-delay' as any]: '0.5s' }}
            />
            <path
              d="M -60 720 C 420 560, 960 820, 1500 580"
              stroke={isDark ? '#FF9442' : '#C84E06'}
              strokeWidth="1.15"
              strokeOpacity={isDark ? 0.34 : 0.22}
              strokeLinecap="round"
              strokeDasharray="90 1500"
              className="invox-contour-pulse"
              style={{ ['--glint-dur' as any]: '13.5s', ['--glint-delay' as any]: '4.2s' }}
            />
          </>
        )}
      </svg>
    </div>
  )
}
