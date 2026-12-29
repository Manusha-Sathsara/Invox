import { type HTMLAttributes, type PointerEvent as ReactPointerEvent, type ReactNode } from 'react'

interface SpotlightCardProps extends HTMLAttributes<HTMLDivElement> {
  children: ReactNode
  rim?: boolean
}

/**
 * Rim-lit container with smooth pointer-tracked warm amber radial spotlight on hover (desktop pointer: fine only).
 * Writes CSS custom properties directly on the card node (never parent) with zero React re-renders.
 */
export function SpotlightCard({
  children,
  className = '',
  rim = true,
  onPointerMove,
  ...props
}: SpotlightCardProps) {
  const handleMove = (e: ReactPointerEvent<HTMLDivElement>) => {
    const el = e.currentTarget
    const rect = el.getBoundingClientRect()
    el.style.setProperty('--sx', `${e.clientX - rect.left}px`)
    el.style.setProperty('--sy', `${e.clientY - rect.top}px`)
    onPointerMove?.(e)
  }

  return (
    <div
      onPointerMove={handleMove}
      className={`invox-spotlight ${rim ? 'invox-card-rim' : ''} ${className}`}
      {...props}
    >
      {children}
    </div>
  )
}
