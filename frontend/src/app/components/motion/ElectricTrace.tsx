import { useId } from 'react'

export interface ElectricWireSpec {
  id: string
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

/**
 * Reusable precision SVG wire network with glowing burnt-amber electrical current pulses
 * traveling smoothly along curved paths (pure GPU stroke-dashoffset).
 * Highlighting an active wire surges brightness & speed cleanly.
 */
export function ElectricTraceCanvas({
  viewBox,
  wires,
  polarity = 'dark',
  className = '',
}: ElectricTraceCanvasProps) {
  const uid = useId().replace(/:/g, '')
  const isDark = polarity === 'dark'

  const baseStroke = isDark ? 'rgba(255, 255, 255, 0.13)' : 'rgba(20, 20, 19, 0.16)'
  const activeBase = isDark ? 'rgba(255, 115, 0, 0.45)' : 'rgba(200, 78, 6, 0.38)'

  return (
    <svg
      viewBox={viewBox}
      fill="none"
      preserveAspectRatio="none"
      aria-hidden="true"
      className={`pointer-events-none ${className}`}
    >
      <defs>
        <filter id={`elec-glow-${uid}`} x="-25%" y="-25%" width="150%" height="150%">
          <feGaussianBlur stdDeviation="3.2" result="blur" />
          <feMerge>
            <feMergeNode in="blur" />
            <feMergeNode in="SourceGraphic" />
          </feMerge>
        </filter>
        <linearGradient id={`elec-grad-${uid}`} x1="0%" y1="0%" x2="100%" y2="0%">
          <stop offset="0%" stopColor="#FF6B00" stopOpacity="0.1" />
          <stop offset="50%" stopColor="#FF9138" stopOpacity="1" />
          <stop offset="100%" stopColor="#FFF0DC" stopOpacity="1" />
        </linearGradient>
      </defs>

      {wires.map((wire) => {
        const len = wire.length ?? 360
        const dur = wire.active ? (wire.duration ?? 2.8) * 0.6 : (wire.duration ?? 2.8)
        const dash = wire.active ? 76 : 52
        return (
          <g key={wire.id}>
            {/* Base conductive hairline */}
            <path
              d={wire.d}
              stroke={wire.active ? activeBase : baseStroke}
              strokeWidth={wire.active ? 1.5 : 1.15}
              strokeLinecap="round"
              style={{ transition: 'stroke 220ms var(--ease-out)' }}
            />
            {/* Outer warm amber glow pulse */}
            <path
              d={wire.d}
              stroke="#FF6B00"
              strokeWidth={wire.active ? 3.2 : 2.3}
              strokeOpacity={isDark ? (wire.active ? 0.92 : 0.62) : wire.active ? 0.78 : 0.55}
              strokeLinecap="round"
              strokeDasharray={`${dash} ${len}`}
              filter={`url(#elec-glow-${uid})`}
              className="invox-electric-pulse"
              style={{
                ['--trace-len' as any]: `${len + dash}`,
                ['--trace-dur' as any]: `${dur}s`,
                ['--trace-delay' as any]: `${wire.delay ?? 0}s`,
              }}
            />
            {/* Crisp bright incandescent spark filament */}
            <path
              d={wire.d}
              stroke={isDark ? '#FFE6C7' : '#FF6B00'}
              strokeWidth={wire.active ? 1.5 : 1.15}
              strokeOpacity={isDark ? 0.95 : 0.9}
              strokeLinecap="round"
              strokeDasharray={`${Math.round(dash * 0.48)} ${len + Math.round(dash * 0.52)}`}
              className="invox-electric-pulse"
              style={{
                ['--trace-len' as any]: `${len + dash}`,
                ['--trace-dur' as any]: `${dur}s`,
                ['--trace-delay' as any]: `${wire.delay ?? 0}s`,
              }}
            />
          </g>
        )
      })}
    </svg>
  )
}
