/**
 * Why the camera cannot be used: the person or the browser refused it, the device has none, or it
 * would not start (another app holds it, say). Each gets its own message.
 */
export type CameraProblem = 'denied' | 'missing' | 'failed'

export class CameraError extends Error {
  readonly problem: CameraProblem

  constructor(problem: CameraProblem) {
    super(`The camera cannot be used: ${problem}`)
    this.name = 'CameraError'
    this.problem = problem
  }
}

/**
 * The camera that faces away from the person, as a phone is held over a receipt; a computer's only
 * camera otherwise. Its frames stay on the device: they are read here and never uploaded (ADR-0019).
 */
export async function openCamera(): Promise<MediaStream> {
  // Missing outside a secure context, and in browsers without camera access.
  if (navigator.mediaDevices?.getUserMedia === undefined) {
    throw new CameraError('missing')
  }
  try {
    return await navigator.mediaDevices.getUserMedia({
      audio: false,
      video: {
        facingMode: { ideal: 'environment' },
        // Enough for a receipt's code at arm's length, little enough to read many times a second.
        width: { ideal: 1280 },
        height: { ideal: 720 },
      },
    })
  } catch (error) {
    throw new CameraError(cameraProblem(error))
  }
}

function cameraProblem(error: unknown): CameraProblem {
  const name = error instanceof Error ? error.name : ''
  switch (name) {
    case 'NotAllowedError':
    case 'SecurityError':
      return 'denied'
    case 'NotFoundError':
    case 'OverconstrainedError':
      return 'missing'
    default:
      return 'failed'
  }
}

/** Turns the camera off, and with it the light that tells the person it is on. */
export function closeCamera(stream: MediaStream | null | undefined) {
  for (const track of stream?.getTracks() ?? []) {
    track.stop()
  }
}
