/** What a QR code can be read from: the camera's video, or a picked photo. */
export type QrSource = HTMLVideoElement | ImageBitmap

/** The text of the first QR code in the source, or `null` when it has none that can be read. */
export type QrReader = (source: QrSource) => Promise<string | null>

/** The part of the Shape Detection API used here; TypeScript's DOM types do not have it yet. */
type BarcodeDetectorClass = {
  new (options: { formats: string[] }): {
    detect(source: QrSource): Promise<{ rawValue: string }[]>
  }
  getSupportedFormats(): Promise<string[]>
}

let chosen: Promise<QrReader> | undefined

/**
 * The browser's own `BarcodeDetector` where it reads QR codes (Chrome on Android, for one), else
 * `@zxing/browser`. ZXing is loaded only then, from a chunk of its own, so the browsers that have a
 * detector never download it. Frames and photos are read on the device: nothing but the code's
 * text is ever sent (ADR-0019).
 */
export function qrReader(): Promise<QrReader> {
  chosen ??= choose().catch((error: unknown) => {
    // A chunk that failed to load (the connection dropped) is tried again next time.
    chosen = undefined
    throw error
  })
  return chosen
}

async function choose(): Promise<QrReader> {
  const Detector = (globalThis as { BarcodeDetector?: BarcodeDetectorClass })
    .BarcodeDetector
  if (Detector !== undefined && (await readsQrCodes(Detector))) {
    const detector = new Detector({ formats: ['qr_code'] })
    return async (source) => {
      const [code] = await detector.detect(source)
      return code?.rawValue ?? null
    }
  }
  const { zxingReader } = await import('./zxingReader')
  return zxingReader()
}

async function readsQrCodes(Detector: BarcodeDetectorClass) {
  try {
    return (await Detector.getSupportedFormats()).includes('qr_code')
  } catch {
    return false
  }
}
