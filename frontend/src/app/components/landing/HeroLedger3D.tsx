import { useEffect, useRef, type MutableRefObject } from 'react'

interface HeroLedger3DProps {
  /** Normalized 0..1 scroll progress updated directly by GSAP ScrollTrigger (no React re-renders). */
  scrollProgressRef: MutableRefObject<number>
  onReady: () => void
  onFallback: () => void
}

function createRoundedSlabGeometry(
  width: number,
  height: number,
  radius: number,
  depth: number,
  THREE: typeof import('three')
) {
  const hw = width / 2
  const hh = height / 2
  const shape = new THREE.Shape()
  shape.moveTo(-hw + radius, -hh)
  shape.lineTo(hw - radius, -hh)
  shape.quadraticCurveTo(hw, -hh, hw, -hh + radius)
  shape.lineTo(hw, hh - radius)
  shape.quadraticCurveTo(hw, hh, hw - radius, hh)
  shape.lineTo(-hw + radius, hh)
  shape.quadraticCurveTo(-hw, hh, -hw, hh - radius)
  shape.lineTo(-hw, -hh + radius)
  shape.quadraticCurveTo(-hw, -hh, -hw + radius, -hh)

  const geo = new THREE.ExtrudeGeometry(shape, {
    depth,
    bevelEnabled: true,
    bevelSegments: 4,
    steps: 1,
    bevelSize: 0.045,
    bevelThickness: 0.045,
  })
  geo.center()
  return geo
}

/**
 * Architectural hero sculpture built with raw Three.js (React 18 safe, zero R3F overhead).
 * Depicts 3 stacked matte-obsidian tenant ledger plates laced by one burnt-amber assertion ribbon.
 * Plates separate vertically as the user scrolls past the hero to illustrate tenant isolation.
 */
export default function HeroLedger3D({
  scrollProgressRef,
  onReady,
  onFallback,
}: HeroLedger3DProps) {
  const mountRef = useRef<HTMLDivElement | null>(null)

  useEffect(() => {
    const container = mountRef.current
    if (!container) return

    let disposed = false
    let rafId = 0
    let cleanupFns: Array<() => void> = []

    const boot = async () => {
      let THREE: typeof import('three')
      try {
        THREE = await import('three')
      } catch {
        if (!disposed) onFallback()
        return
      }
      if (disposed || !mountRef.current) return

      // Check WebGL2/1 context availability before creating renderer
      const testCanvas = document.createElement('canvas')
      const gl =
        testCanvas.getContext('webgl2', { antialias: true, alpha: true }) ||
        testCanvas.getContext('webgl', { antialias: true, alpha: true })
      if (!gl) {
        onFallback()
        return
      }

      const width = container.clientWidth || 620
      const height = container.clientHeight || 560

      const renderer = new THREE.WebGLRenderer({
        antialias: true,
        alpha: true,
        powerPreference: 'default',
      })
      renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2))
      renderer.setSize(width, height)
      renderer.setClearColor(0x000000, 0)
      renderer.toneMapping = THREE.ACESFilmicToneMapping
      renderer.toneMappingExposure = 1.12
      renderer.domElement.style.display = 'block'
      renderer.domElement.style.width = '100%'
      renderer.domElement.style.height = '100%'
      renderer.domElement.style.background = 'transparent'
      container.innerHTML = ''
      container.appendChild(renderer.domElement)

      const handleContextLost = (e: Event) => {
        e.preventDefault()
        if (!disposed) onFallback()
      }
      renderer.domElement.addEventListener('webglcontextlost', handleContextLost)

      const scene = new THREE.Scene()
      const camera = new THREE.PerspectiveCamera(34, width / height, 0.1, 100)
      camera.position.set(0.3, 1.35, 7.2)
      camera.lookAt(0, 0, 0)

      // Calibrated warm studio lighting against ivory canvas (#FAF8F4)
      const hemi = new THREE.HemisphereLight(0xfff7ec, 0x3b3530, 1.35)
      scene.add(hemi)

      const keyLight = new THREE.DirectionalLight(0xfff2e0, 2.7)
      keyLight.position.set(4.5, 6.2, 5.0)
      scene.add(keyLight)

      const rimLight = new THREE.DirectionalLight(0xff7300, 2.5)
      rimLight.position.set(-5.0, 2.0, -3.5)
      scene.add(rimLight)

      const fillLight = new THREE.DirectionalLight(0xd5dee8, 1.1)
      fillLight.position.set(-3.5, -2.5, 4.5)
      scene.add(fillLight)

      const amberBounce = new THREE.PointLight(0xff7a1a, 4.2, 9, 1.6)
      amberBounce.position.set(1.6, 0.6, 2.4)
      scene.add(amberBounce)

      const root = new THREE.Group()
      root.rotation.set(0.28, -0.46, 0.06)
      scene.add(root)

      // Shared geometries & materials for clean disposal
      const slabGeo = createRoundedSlabGeometry(2.85, 1.85, 0.16, 0.14, THREE)
      const stripGeo = new THREE.BoxGeometry(0.95, 0.032, 0.03)
      const lineGeo = new THREE.BoxGeometry(1.45, 0.025, 0.02)

      const obsidianMat = new THREE.MeshPhysicalMaterial({
        color: 0x17171a,
        metalness: 0.42,
        roughness: 0.36,
        clearcoat: 0.35,
        clearcoatRoughness: 0.28,
      })
      const middleSlabMat = new THREE.MeshPhysicalMaterial({
        color: 0x1f1e1d,
        metalness: 0.46,
        roughness: 0.3,
        clearcoat: 0.45,
        clearcoatRoughness: 0.22,
      })
      const edgeMat = new THREE.MeshStandardMaterial({
        color: 0xff7300,
        emissive: 0xc84e06,
        emissiveIntensity: 0.45,
        metalness: 0.25,
        roughness: 0.25,
      })
      const subtleRuleMat = new THREE.MeshStandardMaterial({
        color: 0x5c5750,
        metalness: 0.5,
        roughness: 0.45,
      })

      // 3 Tenant Ledger Plates (base Y positions; separate further on scroll)
      const plateConfigs = [
        { baseY: 0.62, baseX: -0.18, baseZ: -0.12, mat: obsidianMat, spread: 0.72 },
        { baseY: 0.0, baseX: 0.04, baseZ: 0.06, mat: middleSlabMat, spread: 0.0 },
        { baseY: -0.62, baseX: 0.22, baseZ: 0.22, mat: obsidianMat, spread: -0.72 },
      ]

      const plates: Array<{ group: InstanceType<typeof THREE.Group>; cfg: (typeof plateConfigs)[0] }> = []
      for (const cfg of plateConfigs) {
        const g = new THREE.Group()
        g.rotation.x = -Math.PI * 0.42
        g.position.set(cfg.baseX, cfg.baseY, cfg.baseZ)

        const mesh = new THREE.Mesh(slabGeo, cfg.mat)
        g.add(mesh)

        // Subtle machined amber tenant discriminator notch on the front-left edge
        const notch = new THREE.Mesh(stripGeo, edgeMat)
        notch.position.set(-0.78, 0.68, 0.125)
        g.add(notch)

        // Minimal ledger rule lines engraved on the top face
        const rule1 = new THREE.Mesh(lineGeo, subtleRuleMat)
        rule1.position.set(-0.5, 0.2, 0.122)
        g.add(rule1)
        const rule2 = new THREE.Mesh(lineGeo, subtleRuleMat)
        rule2.scale.x = 0.68
        rule2.position.set(-0.73, -0.05, 0.122)
        g.add(rule2)

        root.add(g)
        plates.push({ group: g, cfg })
      }

      // Single continuous burnt-amber glass ribbon lacing the 3 plates (verification flow)
      const ribbonCurve = new THREE.CatmullRomCurve3(
        [
          new THREE.Vector3(-2.18, -0.45, 0.22),
          new THREE.Vector3(-1.38, -0.22, 1.32),
          new THREE.Vector3(0.18, 0.08, 1.56),
          new THREE.Vector3(1.88, 0.42, 0.88),
          new THREE.Vector3(2.24, 0.68, -0.42),
          new THREE.Vector3(1.12, 0.9, -1.36),
          new THREE.Vector3(-0.78, 0.36, -1.48),
          new THREE.Vector3(-2.05, -0.18, -0.78),
        ],
        true,
        'catmullrom',
        0.5
      )

      const ribbonGeo = new THREE.TubeGeometry(ribbonCurve, 144, 0.11, 24, true)
      ribbonGeo.scale(1.0, 0.56, 1.0)
      const ribbonMat = new THREE.MeshPhysicalMaterial({
        color: 0xff6e0a,
        emissive: 0xa03800,
        emissiveIntensity: 0.28,
        metalness: 0.12,
        roughness: 0.14,
        clearcoat: 1.0,
        clearcoatRoughness: 0.08,
        reflectivity: 0.9,
        transparent: true,
        opacity: 0.9,
      })
      const ribbon = new THREE.Mesh(ribbonGeo, ribbonMat)
      ribbon.rotation.z = 0.08
      root.add(ribbon)

      // Subtle wireframe amber echo ring around the ribbon core (very restrained)
      const echoCurve = new THREE.CatmullRomCurve3(
        ribbonCurve.points.map((p) => p.clone().multiplyScalar(1.04)),
        true,
        'catmullrom',
        0.55
      )
      const echoGeo = new THREE.TubeGeometry(echoCurve, 96, 0.014, 8, true)
      const echoMat = new THREE.MeshBasicMaterial({
        color: 0xc84e06,
        transparent: true,
        opacity: 0.42,
      })
      const echo = new THREE.Mesh(echoGeo, echoMat)
      echo.scale.set(1.0, 0.56, 1.0)
      echo.rotation.z = 0.08
      root.add(echo)

      // Pointer & visibility state
      let targetRotX = 0.28
      let targetRotY = -0.46
      let currentRotX = targetRotX
      let currentRotY = targetRotY
      let isVisible = true
      let isTabVisible = !document.hidden
      let smoothScroll = scrollProgressRef.current

      const onPointerMove = (e: PointerEvent) => {
        const nx = (e.clientX / window.innerWidth) * 2 - 1
        const ny = (e.clientY / window.innerHeight) * 2 - 1
        // Gentle ±8° range — refined studio parallax, never dizzying
        targetRotY = -0.46 + nx * 0.2
        targetRotX = 0.28 + ny * 0.14
      }
      window.addEventListener('pointermove', onPointerMove, { passive: true })

      const onVisibility = () => {
        isTabVisible = !document.hidden
      }
      document.addEventListener('visibilitychange', onVisibility)

      const io = new IntersectionObserver(
        ([entry]) => {
          isVisible = entry?.isIntersecting ?? true
        },
        { threshold: 0.01 }
      )
      io.observe(container)

      const ro = new ResizeObserver((entries) => {
        const rect = entries[0]?.contentRect
        if (!rect || rect.width < 10 || rect.height < 10) return
        camera.aspect = rect.width / rect.height
        camera.updateProjectionMatrix()
        renderer.setSize(rect.width, rect.height)
      })
      ro.observe(container)

      // First frame render before signaling ready
      renderer.render(scene, camera)
      onReady()

      const tick = () => {
        if (disposed) return
        rafId = requestAnimationFrame(tick)
        if (!isVisible || !isTabVisible) return

        // Smooth damping on pointer tilt and scroll-driven separation
        smoothScroll += (scrollProgressRef.current - smoothScroll) * 0.09
        currentRotX += (targetRotX + smoothScroll * 0.18 - currentRotX) * 0.06
        currentRotY += (targetRotY + smoothScroll * 0.55 - currentRotY) * 0.06

        root.rotation.x = currentRotX
        root.rotation.y = currentRotY

        for (let i = 0; i < plates.length; i++) {
          const { group, cfg } = plates[i]
          group.position.y = cfg.baseY + cfg.spread * smoothScroll
          group.rotation.z = smoothScroll * (i - 1) * -0.055
        }

        ribbon.rotation.y = smoothScroll * 0.42
        echo.rotation.y = smoothScroll * 0.42

        renderer.render(scene, camera)
      }
      rafId = requestAnimationFrame(tick)

      cleanupFns = [
        () => window.removeEventListener('pointermove', onPointerMove),
        () => document.removeEventListener('visibilitychange', onVisibility),
        () => renderer.domElement.removeEventListener('webglcontextlost', handleContextLost),
        () => io.disconnect(),
        () => ro.disconnect(),
        () => {
          slabGeo.dispose()
          stripGeo.dispose()
          lineGeo.dispose()
          ribbonGeo.dispose()
          echoGeo.dispose()
          obsidianMat.dispose()
          middleSlabMat.dispose()
          edgeMat.dispose()
          subtleRuleMat.dispose()
          ribbonMat.dispose()
          echoMat.dispose()
          renderer.dispose()
          if (renderer.domElement.parentNode === container) {
            container.removeChild(renderer.domElement)
          }
        },
      ]
    }

    boot()

    return () => {
      disposed = true
      cancelAnimationFrame(rafId)
      for (const fn of cleanupFns) fn()
    }
  }, [scrollProgressRef, onReady, onFallback])

  return <div ref={mountRef} className="w-full h-full" aria-hidden="true" />
}
