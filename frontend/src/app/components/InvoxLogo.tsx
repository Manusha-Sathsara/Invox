interface InvoxLogoProps {
  compact?: boolean
  className?: string
  showDot?: boolean
}

/**
 * Brand wordmark rendered directly from the rescued `invox.svg` vector paths.
 * Uses `currentColor` so it adapts cleanly between Ivory Light and Obsidian Dark.
 */
export function InvoxLogo({ compact = false, className = '', showDot = true }: InvoxLogoProps) {
  if (compact) {
    return (
      <span
        className={`inline-flex items-center justify-center w-full h-9 rounded-[9px] border border-[var(--hairline-strong)] bg-[var(--bg-canvas)]/90 shadow-[inset_0_1px_0_rgba(255,255,255,0.06)] ${className}`}
        aria-label="Invox"
      >
        <svg viewBox="0 0 64 64" className="w-6 h-6" fill="none" aria-hidden="true">
          <path d="M20.5 16.5L32 12.5V51.5H20.5V16.5Z" fill="currentColor" />
          <circle cx="43.5" cy="44.5" r="6.5" fill="var(--accent)" />
        </svg>
      </span>
    )
  }

  return (
    <span className={`inline-flex items-center gap-1 select-none ${className}`} aria-label="Invox">
      <svg viewBox="112 248 800 272" className="h-[22px] w-auto" fill="currentColor" aria-hidden="true">
        <path d="M122.2,273.5l50.6-16.1v251.4h-50.6v-235.3Z" />
        <path d="M368.4,413.3v95.4h-48.3v-95.4c0-18-14.8-32.9-32.9-32.9s-30.3,12.2-32.5,28.4v99.9h-48.3v-95.4h-.3c0-2.3,0-4.8.3-7.1v-79h48.3v11.6c10-4.5,21.3-6.8,32.5-6.8,21.6,0,42.2,8.4,57.4,23.8,15.5,15.5,23.8,35.8,23.8,57.4Z" />
        <path d="M417.1,329.2l40.6,104.1,40.3-104.1h52.5l-72.8,179.5h-40.6l-72.8-179.5h52.9Z" />
        <path d="M593,503.6c-11-4.5-20.9-11.3-29.3-19.7-8.4-8.4-15.1-18.4-19.7-29.3-4.8-11.3-7.1-23.2-7.1-35.8s2.3-24.2,7.1-35.8c4.5-10.6,11.3-20.6,19.7-29,8.4-8.4,18.4-15.1,29.3-19.7,11.3-4.8,23.2-7.4,35.8-7.4s24.2,2.6,35.8,7.4c10.6,4.5,20.6,11.3,29,19.7,8.4,8.4,15.1,18,19.7,29,4.8,11.6,7.4,23.5,7.4,35.8s-2.6,24.5-7.4,35.8c-4.5,11-11.3,20.9-19.7,29.3-8.4,8.4-18,15.1-29,19.7-11.6,4.8-23.5,7.1-35.8,7.1s-24.5-2.3-35.8-7.1ZM628.8,462.3c23.8,0,43.5-19.3,43.5-43.5s-19.7-43.5-43.5-43.5-43.5,19.7-43.5,43.5,19.3,43.5,43.5,43.5Z" />
        <path d="M769.9,508.7h-57l65.1-90.9-65.4-88.6h59l35.1,49.6,35.8-49.6h58.7l-65.1,88.9,65.7,90.6h-57.7l-37.1-49.6-37.1,49.6Z" />
      </svg>
      {showDot && (
        <span
          className="w-1.5 h-1.5 rounded-full bg-[var(--accent)] translate-y-1.5"
          aria-hidden="true"
        />
      )}
    </span>
  )
}
