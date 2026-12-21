import { Camera, ClipboardPaste } from 'lucide-react'
import { useId, useState } from 'react'
import { useTranslation } from 'react-i18next'
import type { ScannedReceipt } from '@/api/invoices'
import {
  CameraFeed,
  CameraUnavailable,
  OrSeparator,
  PasteForm,
  PhotoPicker,
  PrivacyNote,
} from '@/components/receipts/ScanParts'
import {
  type ReceiptReading,
  useReceiptReading,
} from '@/components/receipts/useReceiptReading'
import { Button } from '@/components/ui/button'
import { DialogClose } from '@/components/ui/dialog'
import { FieldLegend, FieldSet } from '@/components/ui/field'
import type { CameraProblem } from '@/lib/camera'

type Mode = 'camera' | 'paste'

const modes = [
  { mode: 'camera', label: 'receipts.modes.camera', icon: Camera },
  { mode: 'paste', label: 'receipts.modes.paste', icon: ClipboardPaste },
] as const

/**
 * Scanning a receipt inside the new-transaction dialog, as in the design canvas' "Scan a receipt":
 * the camera, or the code's text pasted, or a photo of it, for a computer or a denied camera. A code
 * read becomes a draft, which the dialog shows next.
 */
export function ScanReceiptPanel({
  onRead,
  onByHand,
}: {
  onRead: (receipt: ScannedReceipt) => void
  /** Back to the form, to type the transaction instead. */
  onByHand: () => void
}) {
  const { t } = useTranslation()
  const [mode, setMode] = useState<Mode>('camera')
  const reading = useReceiptReading(onRead)
  const pasteForm = useId()
  const modeName = useId()

  const choose = (next: Mode) => {
    reading.clearProblem()
    setMode(next)
  }

  return (
    <div className="flex min-h-0 flex-1 flex-col">
      <div className="flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto px-6 pt-3 pb-5">
        <FieldSet className="gap-0">
          <FieldLegend className="sr-only">
            {t('receipts.modes.label')}
          </FieldLegend>
          <div className="grid grid-cols-2 gap-0.5 rounded-[10px] bg-muted p-[3px]">
            {modes.map(({ mode: option, label, icon: Icon }) => (
              <label
                key={option}
                className="flex h-8.5 cursor-pointer items-center justify-center gap-1.5 rounded-lg font-medium text-muted-foreground transition-colors has-checked:bg-background has-checked:text-foreground has-checked:shadow-xs has-focus-visible:ring-3 has-focus-visible:ring-ring/50"
              >
                <input
                  type="radio"
                  name={modeName}
                  value={option}
                  checked={mode === option}
                  onChange={() => choose(option)}
                  className="sr-only"
                />
                <Icon aria-hidden className="size-3.75" />
                {t(label)}
              </label>
            ))}
          </div>
        </FieldSet>

        {mode === 'camera' ? (
          <CameraBox reading={reading} onUseOther={() => choose('paste')} />
        ) : (
          <>
            <PasteForm id={pasteForm} reading={reading} />
            <OrSeparator />
            <PhotoPicker reading={reading} hint={t('receipts.photo.hint')} />
          </>
        )}

        <PrivacyNote />
      </div>

      <div className="flex flex-wrap items-center justify-between gap-3 border-t px-6 py-4">
        <Button
          variant="ghost"
          size="lg"
          className="-ml-3 h-10 px-3 text-foreground/70"
          onClick={onByHand}
        >
          {t('receipts.byHand')}
        </Button>
        <div className="ml-auto flex gap-2">
          <DialogClose asChild>
            <Button
              type="button"
              variant="outline"
              size="lg"
              className="h-10 px-4"
            >
              {t('common.cancel')}
            </Button>
          </DialogClose>
          {mode === 'paste' && (
            <Button
              type="submit"
              form={pasteForm}
              size="lg"
              className="h-10 px-4"
              disabled={reading.busy}
            >
              {t('receipts.paste.read')}
            </Button>
          )}
        </div>
      </div>
    </div>
  )
}

/** The camera's picture in a dark box, or why there is none and what to do instead. */
function CameraBox({
  reading,
  onUseOther,
}: {
  reading: ReceiptReading
  onUseOther: () => void
}) {
  const { t } = useTranslation()
  const [problem, setProblem] = useState<CameraProblem | null>(null)
  // A new feed, and a new request for the camera, each time it is tried again.
  const [attempt, setAttempt] = useState(0)

  return (
    <div className="flex flex-col gap-2.5">
      <div className="relative h-90 overflow-hidden rounded-[14px] bg-neutral-800">
        {problem === null ? (
          <CameraFeed key={attempt} reading={reading} onProblem={setProblem} />
        ) : (
          <CameraUnavailable
            problem={problem}
            onRetry={() => {
              setProblem(null)
              setAttempt(attempt + 1)
            }}
            onUseOther={onUseOther}
          />
        )}
      </div>
      {problem === null && (
        <p className="text-[13px] text-muted-foreground">
          {t('receipts.camera.hint')}
        </p>
      )}
    </div>
  )
}
