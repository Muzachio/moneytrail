import { BrowserQRCodeReader } from '@zxing/browser'
import type { QrReader, QrSource } from './qrReader'

/**
 * A phone's photo can be 4000 pixels wide; a receipt's code is still readable at half that, and
 * ZXing reads every pixel it is given.
 */
const MAX_SIDE = 2048

/**
 * Reads QR codes with ZXing, for the browsers without a `BarcodeDetector` (Safari, Firefox). Only
 * `qrReader` imports this module, and only on those browsers, so that the library is a chunk of its
 * own.
 */
export function zxingReader(): QrReader {
  const reader = new BrowserQRCodeReader()
  const canvas = document.createElement('canvas')
  return async (source) => {
    const [width, height] = fitted(source)
    if (width === 0 || height === 0) {
      return null
    }
    canvas.width = width
    canvas.height = height
    const context = canvas.getContext('2d', { willReadFrequently: true })
    if (context === null) {
      return null
    }
    context.drawImage(source, 0, 0, width, height)
    try {
      return reader.decodeFromCanvas(canvas).getText()
    } catch {
      // ZXing throws when the frame has no code, or one it cannot read: the next frame may.
      return null
    }
  }
}

function fitted(source: QrSource): [number, number] {
  const [width, height] =
    source instanceof HTMLVideoElement
      ? [source.videoWidth, source.videoHeight]
      : [source.width, source.height]
  const scale = Math.min(1, MAX_SIDE / Math.max(width, height, 1))
  return [Math.round(width * scale), Math.round(height * scale)]
}
