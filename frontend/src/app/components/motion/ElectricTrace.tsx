import { useId } from 'react'

export interface ElectricWireSpec {
  id: string
  d: string
  duration?: number
  delay?: number
  /** Kept for backwards compatibility; all paths normalize via pathLength="100". */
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
 * Seamless fluid electrical light-current canvas.
 * Normalizes every wire to pathLength="100" and synchronizes a tapered glowing energy tail
 * with an SVG <animateMotion> luminous plasma orb gliding continuously from start -> end
 * with zero loop jump or abrupt cutoff.
 */
export function ElectricTraceCanvas({
  viewBox,
  wires,
  polarity = 'dark',
  className = '',
}: ElectricTraceCanvasProps) {
  const uid = useId().replace(/:/g, '')
  const isDark = polarity === 'dark'

  const baseStroke = isDark ? 'rgba(255, 255, 255, 0.11)' : 'rgba(20, 20, 19, 0.13)'
  const activeBase = isDark ? 'rgba(255, 115, 0, 0.42)' : 'rgba(200, 78, 6, 0.36)'

  return (
    <svg
      viewBox={viewBox}
      fill="none"
      preserveAspectRatio="none"
      aria-hidden="true"
      className={`pointer-events-none ${className}`}
    >
      <defs>
        <filter id={`elec-bloom-${uid}`} x="-40%" y="-40%" width="180%" height="180%">
          <feGaussianBlur stdDeviation="3.4" result="blur" />
          <feMerge>
            <feMergeNode in="blur" />
            <feMergeNode in="SourceGraphic" />
          </feMerge>
        </filter>
        <radialGradient id={`elec-orb-${uid}`} cx="50%" cy="50%" r="50%">
          <stop offset="0%" stopColor="#FFF7EB" stopOpacity="1" />
          <stop offset="35%" stopColor="#FF963B" stopOpacity="0.95" />
          <stop offset="70%" stopColor="#FF6B00" stopOpacity="0.45" />
          <stop offset="100%" stopColor="#FF6B00" stopOpacity="0" />
        </radialGradient>
      </defs>

      {wires.map((wire) => {
        const pathId = `wire-${uid}-${wire.id}`
        const durSec = wire.active ? (wire.duration ?? 2.6) * 0.72 : (wire.duration ?? 2.8)
        const delaySec = wire.delay ?? 0
        const durStr = `${durSec.toFixed(2)}s`
        const delayStr = `${delaySec.toFixed(2)}s`

        return (
          <g key={wire.id}>
            {/* Hidden reference path for <animateMotion> orb tracking */}
            <path id={pathId} d={wire.d} fill="none" stroke="none" />

            {/* Conductive base hairline */}
            <path
              d={wire.d}
              stroke={wire.active ? activeBase : baseStroke}
              strokeWidth={wire.active ? 1.5 : 1.1}
              strokeLinecap="round"
              style={{ transition: 'stroke 320ms var(--ease-out)' }}
            />

            {/* Seamless wide glowing outer sheath (enters before 0 and exits past 100) */}
            <path
              d={wire.d}
              pathLength={100}
              stroke="#FF6B00"
              strokeWidth={wire.active ? 3.4 : 2.3}
              strokeOpacity={isDark ? (wire.active ? 0.85 : 0.48) : wire.active ? 0.72 : 0.45}
              strokeLinecap="round"
              strokeDasharray="24 136"
              strokeDashoffset="136"
              filter={`url(#elec-bloom-${uid})`}
              className="invox-wire-stream"
              style={{
                ['--stream-dur' as any]: durStr,
                ['--stream-delay' as any]: delayStr,
              }}
            />

            {/* Seamless hot inner filament synchronized right behind the plasma head */}
            <path
              d={wire.d}
              pathLength={100}
              stroke={isDark ? '#FFE7C9' : '#FF7A1A'}
              strokeWidth={wire.active ? 1.6 : 1.15}
              strokeOpacity={isDark ? (wire.active ? 0.96 : 0.75) : 0.88}
              strokeLinecap="round"
              strokeDasharray="11 149"
              strokeDashoffset="149"
              className="invox-wire-filament"
              style={{
                ['--stream-dur' as any]: durStr,
                ['--stream-delay' as any]: delayStr,
              }}
            />

            {/* Smooth physical luminous orb gliding along exact curve geometry */}
            <circle
              r={wire.active ? 6.5 : 4.5}
              fill={`url(#elec-orb-${uid})`}
              className="invox-motion-orb"
            >
              <animateMotion
                dur={durStr}
                begin={delayStr}
                repeatCount="indefinite"
                calcMode="spline"
                keyPoints="0;1"
                keyTimes="0;1"
                keySplines="0.4 0 0.2 1"
              >
                <mpath href={`#${pathId}`} />
              </animateMotion>
              <animate
                attributeName="opacity"
                values="0;0.95;1;0.95;0"
                keyTimes="0;0.1;0.5;0.9;1"
                dur={durStr}
                begin={delayStr}
                repeatCount="indefinite"
              />
            </circle>
          </g>
        )
      })}
    </svg>
  )
}
