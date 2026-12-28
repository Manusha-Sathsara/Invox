import { MotionConfig } from 'motion/react'
import { RouterProvider } from 'react-router'
import { Toaster } from 'sonner'
import { router } from './routes'

export default function App() {
  return (
    <MotionConfig reducedMotion="user">
      <RouterProvider router={router} />
      <Toaster
        position="bottom-right"
        richColors={false}
        toastOptions={{
          style: {
            background: 'var(--bg-surface)',
            color: 'var(--text-primary)',
            border: '1px solid var(--hairline-strong)',
            borderRadius: '10px',
            fontSize: '13px',
            fontFamily: 'var(--font-sans)',
            boxShadow: 'var(--shadow-md)',
          },
        }}
      />
    </MotionConfig>
  )
}
