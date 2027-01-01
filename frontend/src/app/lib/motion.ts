import { useEffect, useState } from 'react'
import type { Transition, Variants } from 'motion/react'

// Unified motion tokens (emil-design-eng: strong ease-out, ease-in-out, drawer)
export const EASE_OUT_EXPO: [number, number, number, number] = [0.23, 1, 0.32, 1]
export const EASE_IN_OUT: [number, number, number, number] = [0.77, 0, 0.175, 1]
export const EASE_DRAWER: [number, number, number, number] = [0.32, 0.72, 0, 1]

export const DURATION = {
  fast: 0.15,
  menu: 0.18,
  exit: 0.14,
  panel: 0.28,
  panelExit: 0.2,
  enter: 0.34,
} as const

export const SPRING_INDICATOR: Transition = {
  type: 'spring',
  stiffness: 420,
  damping: 36,
  mass: 0.8,
}

export const TRANSITION_FAST: Transition = {
  duration: DURATION.fast,
  ease: EASE_OUT_EXPO,
}

export const TRANSITION_ENTER: Transition = {
  duration: DURATION.enter,
  ease: EASE_OUT_EXPO,
}

export const fadeRise: Variants = {
  hidden: { opacity: 0, y: 10 },
  visible: {
    opacity: 1,
    y: 0,
    transition: { duration: DURATION.enter, ease: EASE_OUT_EXPO },
  },
}

export const staggerList: Variants = {
  hidden: { opacity: 0 },
  visible: {
    opacity: 1,
    transition: { staggerChildren: 0.045, delayChildren: 0.03 },
  },
}

export const TAP_SCALE = { scale: 0.97 }

export function useAnimatedNumber(target: number, durationMs = 380): number {
  const [display, setDisplay] = useState(target)

  useEffect(() => {
    const start = display
    const delta = target - start
    if (Math.abs(delta) < 0.01) {
      setDisplay(target)
      return
    }
    const reduced =
      typeof window !== 'undefined' &&
      window.matchMedia?.('(prefers-reduced-motion: reduce)').matches
    if (reduced) {
      setDisplay(target)
      return
    }
    let raf = 0
    const startedAt = performance.now()
    const tick = (now: number) => {
      const progress = Math.min(1, (now - startedAt) / durationMs)
      const eased = 1 - Math.pow(1 - progress, 3)
      setDisplay(start + delta * eased)
      if (progress < 1) {
        raf = requestAnimationFrame(tick)
      }
    }
    raf = requestAnimationFrame(tick)
    return () => cancelAnimationFrame(raf)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [target, durationMs])

  return display
}
