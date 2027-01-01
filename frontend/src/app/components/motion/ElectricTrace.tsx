import { useEffect, useRef } from 'react'

export interface ElectricWireSpec {
  id: string
  /** SVG cubic bezier path in the form "M x0 y0 C cx1 cy1, cx2 cy2, x1 y1" (supports chained C segments). */
  d: string
  duration?: number
  delay?: number
  length?: number
  active?: boolean
}

interface ElectricTraceCanvasProps {
  viewBox: string
  wires: ElectricWireSpec[]
  polarity?: 'dark' | 'light'
  className?: string
}

interface CubicSeg {
  x0: number
  y0: number
  x1: number
  y1: number
  x2: number
  y2: number
  x3: number
  y3: number
}

function parseCubicSegments(d: string): CubicSeg[] {
  const tokens = d.match(/[MLCmlc]|-?\d*\.?\d+/g) || []
  const segs: CubicSeg[] = []
  let i = 0
  let cx = 0
  let cy = 0
  let cmd = ''

  while (i < tokens.length) {
    const t = tokens[i]
    if (/^[MLCmlc]$/.test(t)) {
      cmd = t
      i++
      continue
    }
    if (cmd === 'M') {
      cx = parseFloat(tokens[i++])
      cy = parseFloat(tokens[i++])
      cmd = 'L'
    } else if (cmd === 'L') {
      const nx = parseFloat(tokens[i++])
      const ny = parseFloat(tokens[i++])
      segs.push({
        x0: cx,
        y0: cy,
        x1: cx + (nx - cx) / 3,
        y1: cy + (ny - cy) / 3,
        x2: cx + ((nx - cx) * 2) / 3,
        y2: cy + ((ny - cy) * 2) / 3,
        x3: nx,
        y3: ny,
      })
      cx = nx
      cy = ny
    } else if (cmd === 'C') {
      const x1 = parseFloat(tokens[i++])
      const y1 = parseFloat(tokens[i++])
      const x2 = parseFloat(tokens[i++])
      const y2 = parseFloat(tokens[i++])
      const x3 = parseFloat(tokens[i++])
      const y3 = parseFloat(tokens[i++])
      segs.push({ x0: cx, y0: cy, x1, y1, x2, y2, x3, y3 })
      cx = x3
      cy = y3
    } else {
      i++
    }
  }
  return segs
}

function evalChain(segs: CubicSeg[], tGlobal: number): { x: number; y: number } {
  const n = segs.length
  if (n === 0) return { x: 0, y: 0 }
  const clamped = Math.max(0, Math.min(1, tGlobal))
  const scaled = clamped * n
  const idx = Math.min(n - 1, Math.floor(scaled))
  const t = scaled - idx
  const s = segs[idx]
  const mt = 1 - t
  const mt2 = mt * mt
  const t2 = t * t
  return {
    x: mt2 * mt * s.x0 + 3 * mt2 * t * s.x1 + 3 * mt * t2 * s.x2 + t2 * t * s.x3,
    y: mt2 * mt * s.y0 + 3 * mt2 * t * s.y1 + 3 * mt * t2 * s.y2 + t2 * t * s.y3,
  }
}

/**
 * Ultra-smooth DPR-aware HTML5 Canvas fiber-optic light renderer.
 * Draws razor-thin hairline conduits with exponentially tapered photon light streams
 * and additive pinpoint head illumination — zero blunt SVG dash "sausages", zero loop jumps,
 * and smooth lerped intensity transitions on hover.
 */
export function ElectricTraceCanvas({
  viewBox,
  wires,
  polarity = 'dark',
  className = '',
}: ElectricTraceCanvasProps) {
  const canvasRef = useRef<HTMLCanvasElement | null>(null)
  const wiresRef = useRef(wires)
  wiresRef.current = wires

  useEffect(() => {
    const canvas = canvasRef.current
    if (!canvas) return
    const ctx = canvas.getContext('2d')
    if (!ctx) return

    const parts = viewBox.trim().split(/\s+/).map(Number)
    const vbW = parts[2] || 1200
    const vbH = parts[3] || 360

    const reduced = window.matchMedia('(prefers-reduced-motion: reduce)').matches
    const isDark = polarity === 'dark'

    // Per-wire animation state (smoothly lerped active weight so hover never restarts pulses)
    const parsedMap = new Map<
      string,
      {
        segs: CubicSeg[]
        phase: number
        activeWeight: number
      }
    >()

    const syncParsed = () => {
      for (const w of wiresRef.current) {
        if (!parsedMap.has(w.id)) {
          const dur = w.duration ?? 3.1
          const initialPhase = -((w.delay ?? 0) / dur)
          parsedMap.set(w.id, {
            segs: parseCubicSegments(w.d),
            phase: initialPhase,
            activeWeight: w.active ? 1 : 0,
          })
        }
      }
    }
    syncParsed()

    let width = canvas.clientWidth || vbW
    let height = canvas.clientHeight || vbH
    let dpr = Math.min(window.devicePixelRatio || 1, 2)

    const resize = () => {
      width = Math.max(canvas.clientWidth, 1)
      height = Math.max(canvas.clientHeight, 1)
      dpr = Math.min(window.devicePixelRatio || 1, 2)
      canvas.width = Math.round(width * dpr)
      canvas.height = Math.round(height * dpr)
    }
    resize()

    const ro = new ResizeObserver(resize)
    ro.observe(canvas)

    let visible = true
    const io = new IntersectionObserver(
      ([entry]) => {
        visible = entry?.isIntersecting ?? true
      },
      { threshold: 0.01 }
    )
    io.observe(canvas)

    let rafId = 0
    let lastTime = performance.now()

    const drawFrame = (now: number) => {
      const dt = Math.min(0.05, Math.max(0.001, (now - lastTime) * 0.001))
      lastTime = now

      if (!visible || document.hidden) {
        if (!reduced) rafId = requestAnimationFrame(drawFrame)
        return
      }

      syncParsed()

      ctx.setTransform(dpr, 0, 0, dpr, 0, 0)
      ctx.clearRect(0, 0, width, height)

      const sx = width / vbW
      const sy = height / vbH

      const currentWires = wiresRef.current

      for (const wire of currentWires) {
        const state = parsedMap.get(wire.id)
        if (!state || state.segs.length === 0) continue

        // Smooth hover intensity lerp (no jarring snap or pulse restart)
        const targetActive = wire.active ? 1 : 0
        state.activeWeight += (targetActive - state.activeWeight) * Math.min(1, dt * 6.5)
        const act = state.activeWeight

        // Advance photon phase smoothly across [-0.24 .. 1.24] so it enters & exits imperceptibly
        const baseDur = wire.duration ?? 3.1
        const speed = (1 / baseDur) * (1 + act * 0.32)
        if (!reduced) {
          state.phase += dt * speed
          if (state.phase > 1.26) {
            state.phase -= 1.52
          }
        }

        // 1. Hairline base conduit
        ctx.save()
        ctx.globalCompositeOperation = 'source-over'
        ctx.beginPath()
        const first = state.segs[0]
        ctx.moveTo(first.x0 * sx, first.y0 * sy)
        for (const s of state.segs) {
          ctx.bezierCurveTo(
            s.x1 * sx,
            s.y1 * sy,
            s.x2 * sx,
            s.y2 * sy,
            s.x3 * sx,
            s.y3 * sy
          )
        }
        ctx.lineCap = 'round'
        ctx.lineWidth = 1.05 + act * 0.3
        ctx.strokeStyle = isDark
          ? `rgba(${Math.round(255)}, ${Math.round(255 - act * 135)}, ${Math.round(255 - act * 235)}, ${(0.1 + act * 0.24).toFixed(3)})`
          : `rgba(${Math.round(20 + act * 180)}, ${Math.round(20 + act * 58)}, ${Math.round(19 - act * 13)}, ${(0.12 + act * 0.2).toFixed(3)})`
        ctx.stroke()
        ctx.restore()

        if (reduced) continue

        // 2. Exponentially tapered photon light trail (fine razor filament — never a blunt sausage!)
        const headT = state.phase
        const tailLen = 0.28 + act * 0.1
        const steps = 28

        if (headT > -0.02 && headT - tailLen < 1.02) {
          ctx.save()
          ctx.globalCompositeOperation = isDark ? 'lighter' : 'source-over'
          ctx.lineCap = 'round'

          // Smooth envelope at start/end of wire so photon fades gently out of chip and into node
          const endFade =
            Math.min(1, Math.max(0, (headT + 0.04) / 0.14)) *
            Math.min(1, Math.max(0, (1.16 - headT) / 0.18))

          for (let k = 0; k < steps; k++) {
            const fracA = k / steps // 0 = head, 1 = tail tip
            const fracB = (k + 1) / steps
            const tA = headT - fracA * tailLen
            const tB = headT - fracB * tailLen
            if (tA < 0 && tB < 0) break
            if (tA > 1 && tB > 1) continue

            const pA = evalChain(state.segs, tA)
            const pB = evalChain(state.segs, tB)

            // Steep exponential light falloff: sharp glowing front dissolving into wispy tail
            const falloff = Math.pow(1 - fracA, 2.75) * endFade
            if (falloff < 0.004) continue

            // Soft outer atmospheric warm haze along the wire
            ctx.beginPath()
            ctx.moveTo(pA.x * sx, pA.y * sy)
            ctx.lineTo(pB.x * sx, pB.y * sy)
            ctx.lineWidth = (2.6 + act * 1.4) * (0.35 + 0.65 * (1 - fracA))
            ctx.strokeStyle = isDark
              ? `rgba(255, 107, 0, ${(falloff * (0.28 + act * 0.2)).toFixed(3)})`
              : `rgba(220, 88, 12, ${(falloff * (0.24 + act * 0.16)).toFixed(3)})`
            ctx.stroke()

            // Crisp pinpoint fiber-optic core filament (0.45px -> 1.35px)
            ctx.beginPath()
            ctx.moveTo(pA.x * sx, pA.y * sy)
            ctx.lineTo(pB.x * sx, pB.y * sy)
            ctx.lineWidth = 0.45 + (0.85 + act * 0.35) * Math.pow(1 - fracA, 1.5)
            const hotMix = Math.pow(1 - fracA, 2.2)
            const r = 255
            const g = Math.round(118 + hotMix * 126)
            const b = Math.round(16 + hotMix * 195)
            ctx.strokeStyle = isDark
              ? `rgba(${r}, ${g}, ${b}, ${(falloff * (0.82 + act * 0.18)).toFixed(3)})`
              : `rgba(224, ${Math.round(86 + hotMix * 55)}, ${Math.round(10 + hotMix * 28)}, ${(falloff * 0.85).toFixed(3)})`
            ctx.stroke()
          }

          // 3. Soft pinpoint radial light flare at leading photon head (only when on wire)
          if (headT >= 0 && headT <= 1) {
            const headPt = evalChain(state.segs, headT)
            const hx = headPt.x * sx
            const hy = headPt.y * sy
            const headFade =
              Math.min(1, headT / 0.08) * Math.min(1, (1 - headT) / 0.08)
            const glowR = 13 + act * 6
            const grad = ctx.createRadialGradient(hx, hy, 0, hx, hy, glowR)
            if (isDark) {
              grad.addColorStop(0, `rgba(255, 245, 232, ${(0.9 * headFade).toFixed(3)})`)
              grad.addColorStop(0.22, `rgba(255, 138, 42, ${(0.55 * headFade).toFixed(3)})`)
              grad.addColorStop(0.55, `rgba(255, 107, 0, ${(0.18 * headFade).toFixed(3)})`)
              grad.addColorStop(1, 'rgba(255, 107, 0, 0)')
            } else {
              grad.addColorStop(0, `rgba(255, 130, 35, ${(0.75 * headFade).toFixed(3)})`)
              grad.addColorStop(0.4, `rgba(200, 78, 6, ${(0.28 * headFade).toFixed(3)})`)
              grad.addColorStop(1, 'rgba(200, 78, 6, 0)')
            }
            ctx.fillStyle = grad
            ctx.beginPath()
            ctx.arc(hx, hy, glowR, 0, Math.PI * 2)
            ctx.fill()
          }

          ctx.restore()
        }
      }

      if (!reduced) {
        rafId = requestAnimationFrame(drawFrame)
      }
    }

    rafId = requestAnimationFrame(drawFrame)

    return () => {
      cancelAnimationFrame(rafId)
      ro.disconnect()
      io.disconnect()
    }
  }, [viewBox, polarity])

  return (
    <canvas
      ref={canvasRef}
      aria-hidden="true"
      className={`pointer-events-none block ${className}`}
    />
  )
}
