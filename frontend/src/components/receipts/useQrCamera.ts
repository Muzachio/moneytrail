import { useEffect, useEffectEvent, useRef, useState } from 'react'
import {
  CameraError,
  type CameraProblem,
  closeCamera,
  openCamera,
} from '@/lib/camera'
import { type QrReader, qrReader } from '@/lib/qrReader'
import { isIos } from '@/pwa/install'

/** About three frames a second: quick enough to feel instant, light on a phone's battery. */
const SCAN_INTERVAL_MS = 300

/**
 * For about the first second, Safari on an iPhone paints a camera held upright at 9/16 of its size,
 * with bars around it, whatever `object-fit` says. No event is known to mark when that ends, so the
 * picture is given this long to settle.
 */
const IOS_SETTLE_MS = 1200

/** `starting` lasts until the picture is fit to be shown; frames may be read before that. */
export type CameraState = 'starting' | 'on' | CameraProblem

/**
 * Turns the camera on into `videoRef` while the component is mounted, and reads a frame every few
 * hundred milliseconds, unless `paused`, handing each code found to `onCode`. The frames never leave
 * the device. Unmounting turns the camera off; mounting again (a new `key`) tries it again.
 */
export function useQrCamera({
  onCode,
  onProblem,
  paused,
}: {
  onCode: (text: string) => void
  onProblem?: (problem: CameraProblem) => void
  paused: boolean
}) {
  const videoRef = useRef<HTMLVideoElement>(null)
  const [state, setState] = useState<CameraState>('starting')
  const isPaused = useEffectEvent(() => paused)
  const found = useEffectEvent((text: string) => {
    if (!paused) {
      onCode(text)
    }
  })
  const failed = useEffectEvent((problem: CameraProblem) => {
    setState(problem)
    onProblem?.(problem)
  })

  useEffect(() => {
    let stream: MediaStream | undefined
    let timer: ReturnType<typeof setTimeout> | undefined
    let settling: ReturnType<typeof setTimeout> | undefined
    let stopped = false

    const scan = async (read: QrReader, video: HTMLVideoElement) => {
      if (!isPaused()) {
        // A frame that cannot be read yet (the video is still starting) is just skipped.
        const text = await read(video).catch(() => null)
        if (text !== null && !stopped) {
          found(text)
        }
      }
      if (!stopped) {
        timer = setTimeout(() => void scan(read, video), SCAN_INTERVAL_MS)
      }
    }

    void (async () => {
      try {
        stream = await openCamera()
        const read = await qrReader()
        const video = videoRef.current
        if (stopped || video === null) {
          closeCamera(stream)
          return
        }
        video.srcObject = stream
        // Muted and inline, so that browsers play it without a tap.
        await video.play().catch(() => undefined)
        if (!stopped) {
          if (isIos()) {
            settling = setTimeout(() => setState('on'), IOS_SETTLE_MS)
          } else {
            setState('on')
          }
          void scan(read, video)
        }
      } catch (error) {
        closeCamera(stream)
        if (!stopped) {
          failed(error instanceof CameraError ? error.problem : 'failed')
        }
      }
    })()

    return () => {
      stopped = true
      clearTimeout(timer)
      clearTimeout(settling)
      closeCamera(stream)
    }
  }, [])

  return { videoRef, state }
}
