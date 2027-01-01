import { useEffect, useRef, useState, type MutableRefObject } from 'react'

interface HeroEclipseShaderProps {
  /** Normalized 0..1 scroll progress updated directly by GSAP ScrollTrigger. */
  scrollProgressRef?: MutableRefObject<number>
  /** Visual framing: 'hero' (horizon arc rising at bottom), 'center' (404 / callback ring), 'corner' (login bottom arc). */
  variant?: 'hero' | 'center' | 'corner'
  className?: string
}

const VERTEX_SHADER = `
  varying vec2 vUv;
  void main() {
    vUv = uv;
    gl_Position = vec4(position, 1.0);
  }
`

const FRAGMENT_SHADER = `
  precision highp float;
  varying vec2 vUv;
  uniform float uTime;
  uniform vec2 uResolution;
  uniform vec2 uMouse;
  uniform float uScroll;
  uniform float uMode; // 0.0 = hero bottom arc, 1.0 = centered ring (404), 2.0 = login lower arc

  float hash(vec2 p) {
    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453123);
  }

  float noise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);
    return mix(
      mix(hash(i + vec2(0.0, 0.0)), hash(i + vec2(1.0, 0.0)), u.x),
      mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), u.x),
      u.y
    );
  }

  float fbm(vec2 p) {
    float v = 0.0;
    float a = 0.5;
    for (int i = 0; i < 4; i++) {
      v += a * noise(p);
      p = p * 2.03 + vec2(1.7, 9.2);
      a *= 0.5;
    }
    return v;
  }

  void main() {
    vec2 uv = vUv;
    float aspect = uResolution.x / max(uResolution.y, 1.0);
    vec2 p = (uv - 0.5) * vec2(aspect, 1.0);

    // Center & radius calibrated per placement
    vec2 center = vec2(0.0, -0.50 + uScroll * 0.14);
    float radius = 0.64 + uScroll * 0.08;

    if (uMode > 0.5 && uMode < 1.5) {
      center = vec2(0.0, 0.02);
      radius = 0.25;
    } else if (uMode >= 1.5) {
      center = vec2(0.0, -0.62);
      radius = 0.44;
    }

    // Subtle pointer tilt of eclipse light axis
    center += uMouse * 0.035;

    vec2 dVec = p - center;
    float dist = length(dVec);
    float angle = atan(dVec.y, dVec.x);

    // Organic breathing solar rhythm + gentle convection noise
    float breath = 1.0 + 0.14 * sin(uTime * 0.92) + 0.06 * sin(uTime * 1.7 + 1.1);
    float turb = fbm(vec2(angle * 2.6 + uTime * 0.14, dist * 4.2 - uTime * 0.16));
    float coronaDist = dist - radius;

    // Bright thin incandescent rim right along the eclipse edge
    float rim = exp(-abs(coronaDist) * (42.0 - uScroll * 7.0)) * (1.2 + 0.35 * turb);

    // Wide outer atmospheric burnt-amber corona bloom
    float outerBloom = exp(-max(coronaDist, 0.0) * (5.2 - uScroll * 1.2)) * (0.72 + 0.32 * turb);

    // Soft top-hemisphere directional flare (brighter above the eclipse horizon)
    float directional = smoothstep(-0.35, 0.78, sin(angle + uMouse.x * 0.35));
    float topBias = mix(0.55, 1.25, directional);

    // Dark obsidian core occluding the center cleanly
    float coreMask = smoothstep(-0.022, 0.014, coronaDist);

    float intensity = (rim * 1.18 + outerBloom * 0.82) * topBias * breath;
    intensity *= mix(0.2, 1.0, coreMask);

    // Palette: deep copper -> burnt WSO2 amber (#FF6B00) -> incandescent warm gold core
    vec3 deepCopper = vec3(0.42, 0.11, 0.01);
    vec3 wso2Amber  = vec3(1.0, 0.42, 0.02);
    vec3 hotCream   = vec3(1.0, 0.84, 0.62);

    vec3 col = mix(deepCopper, wso2Amber, smoothstep(0.05, 0.68, intensity));
    col = mix(col, hotCream, smoothstep(0.78, 1.55, intensity));

    // Fine dither micro-grain eliminates 8-bit banding completely
    float grain = (hash(gl_FragCoord.xy + fract(uTime) * 37.0) - 0.5) * 0.016;
    col = max(col * intensity + grain, 0.0);

    float alpha = clamp(intensity * 1.12, 0.0, 1.0);
    gl_FragColor = vec4(col, alpha);
  }
`

/**
 * Breathing volumetric burnt-amber solar eclipse rendered via lightweight GLSL fragment shader
 * (zero heavy 3D meshes), paired with an instant pure-CSS breathing radial fallback so mobile,
 * reduced-motion, and first-paint always look radiant with zero blank frames.
 */
export function HeroEclipseShader({
  scrollProgressRef,
  variant = 'hero',
  className = '',
}: HeroEclipseShaderProps) {
  const mountRef = useRef<HTMLDivElement | null>(null)
  const [shaderActive, setShaderActive] = useState(false)

  useEffect(() => {
    const container = mountRef.current
    if (!container) return

    const reduced = window.matchMedia('(prefers-reduced-motion: reduce)').matches
    const isDesktop = window.matchMedia('(min-width: 768px)').matches
    if (reduced || !isDesktop) return

    let disposed = false
    let rafId = 0
    let cleanups: Array<() => void> = []

    const init = async () => {
      let THREE: typeof import('three')
      try {
        THREE = await import('three')
      } catch {
        return
      }
      if (disposed || !mountRef.current) return

      const probe = document.createElement('canvas')
      const gl = probe.getContext('webgl2') || probe.getContext('webgl')
      if (!gl) return

      const w = Math.max(container.clientWidth, 320)
      const h = Math.max(container.clientHeight, 260)

      const renderer = new THREE.WebGLRenderer({
        antialias: false,
        alpha: true,
        powerPreference: 'default',
      })
      renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 1.75))
      renderer.setSize(w, h)
      renderer.setClearColor(0x000000, 0)
      renderer.domElement.style.display = 'block'
      renderer.domElement.style.width = '100%'
      renderer.domElement.style.height = '100%'
      container.innerHTML = ''
      container.appendChild(renderer.domElement)

      const onLost = (e: Event) => {
        e.preventDefault()
        if (!disposed) setShaderActive(false)
      }
      renderer.domElement.addEventListener('webglcontextlost', onLost)

      const scene = new THREE.Scene()
      const camera = new THREE.OrthographicCamera(-1, 1, 1, -1, 0, 1)

      const modeVal = variant === 'center' ? 1.0 : variant === 'corner' ? 2.0 : 0.0
      const uniforms = {
        uTime: { value: 0 },
        uResolution: { value: new THREE.Vector2(w, h) },
        uMouse: { value: new THREE.Vector2(0, 0) },
        uScroll: { value: 0 },
        uMode: { value: modeVal },
      }

      const geo = new THREE.PlaneGeometry(2, 2)
      const mat = new THREE.ShaderMaterial({
        vertexShader: VERTEX_SHADER,
        fragmentShader: FRAGMENT_SHADER,
        uniforms,
        transparent: true,
        depthTest: false,
        depthWrite: false,
      })
      const mesh = new THREE.Mesh(geo, mat)
      scene.add(mesh)

      let targetMx = 0
      let targetMy = 0
      let smoothMx = 0
      let smoothMy = 0
      let smoothScroll = 0
      let visible = true

      const onPointer = (e: PointerEvent) => {
        targetMx = (e.clientX / window.innerWidth) * 2 - 1
        targetMy = -((e.clientY / window.innerHeight) * 2 - 1)
      }
      window.addEventListener('pointermove', onPointer, { passive: true })

      const io = new IntersectionObserver(
        ([entry]) => {
          visible = entry?.isIntersecting ?? true
        },
        { threshold: 0.01 }
      )
      io.observe(container)

      const ro = new ResizeObserver((entries) => {
        const rect = entries[0]?.contentRect
        if (!rect || rect.width < 10 || rect.height < 10) return
        renderer.setSize(rect.width, rect.height)
        uniforms.uResolution.value.set(rect.width, rect.height)
      })
      ro.observe(container)

      const startAt = performance.now()
      renderer.render(scene, camera)
      setShaderActive(true)

      const tick = (now: number) => {
        if (disposed) return
        rafId = requestAnimationFrame(tick)
        if (!visible || document.hidden) return

        uniforms.uTime.value = (now - startAt) * 0.001
        smoothMx += (targetMx - smoothMx) * 0.055
        smoothMy += (targetMy - smoothMy) * 0.055
        const desiredScroll = scrollProgressRef?.current ?? 0
        smoothScroll += (desiredScroll - smoothScroll) * 0.08

        uniforms.uMouse.value.set(smoothMx, smoothMy)
        uniforms.uScroll.value = smoothScroll

        renderer.render(scene, camera)
      }
      rafId = requestAnimationFrame(tick)

      cleanups = [
        () => window.removeEventListener('pointermove', onPointer),
        () => renderer.domElement.removeEventListener('webglcontextlost', onLost),
        () => io.disconnect(),
        () => ro.disconnect(),
        () => {
          geo.dispose()
          mat.dispose()
          renderer.dispose()
          if (renderer.domElement.parentNode === container) {
            container.removeChild(renderer.domElement)
          }
        },
      ]
    }

    init()

    return () => {
      disposed = true
      cancelAnimationFrame(rafId)
      for (const fn of cleanups) fn()
    }
  }, [scrollProgressRef, variant])

  const fallbackStyle =
    variant === 'center'
      ? {
          background:
            'radial-gradient(circle at 50% 50%, #070709 21%, rgba(255,107,0,0.88) 23.5%, rgba(255,107,0,0.28) 32%, transparent 56%)',
        }
      : variant === 'corner'
        ? {
            background:
              'radial-gradient(ellipse 80% 62% at 50% 102%, #070709 44%, rgba(255,120,25,0.85) 47%, rgba(255,107,0,0.28) 59%, transparent 80%)',
          }
        : {
            background:
              'radial-gradient(ellipse 62% 76% at 50% 102%, #070709 42%, rgba(255,120,20,0.94) 46%, rgba(255,107,0,0.42) 58%, rgba(160,48,0,0.12) 72%, transparent 86%)',
          }

  return (
    <div aria-hidden="true" className={`pointer-events-none absolute inset-0 overflow-hidden ${className}`}>
      {/* Instant pure-CSS breathing eclipse fallback */}
      <div
        className={`invox-animate-eclipse absolute inset-0 transition-opacity duration-500 ${
          shaderActive ? 'opacity-0' : 'opacity-100'
        }`}
        style={fallbackStyle}
      />
      {/* High-precision GLSL breathing volumetric shader layer */}
      <div
        ref={mountRef}
        className={`absolute inset-0 transition-opacity duration-500 ${
          shaderActive ? 'opacity-100' : 'opacity-0'
        }`}
      />
    </div>
  )
}
