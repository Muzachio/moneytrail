import { CameraOff, ImageIcon, ShieldCheck, TriangleAlert } from 'lucide-react'
import { type ReactNode, useId, useState } from 'react'
import { useTranslation } from 'react-i18next'
import {
  type CodeSource,
  type ReadingProblem,
  readingMessage,
  type ReceiptReading,
} from '@/components/receipts/useReceiptReading'
import { useQrCamera } from '@/components/receipts/useQrCamera'
import { Button } from '@/components/ui/button'
import { Label } from '@/components/ui/label'
import { Textarea } from '@/components/ui/textarea'
import type { CameraProblem } from '@/lib/camera'
import { cn } from '@/lib/utils'

/** The four corners the code should be held inside, as in the design canvas. */
function ViewFinder({ className }: { className?: string }) {
  const corner = 'absolute size-7 border-white'
  return (
    <span aria-hidden className={cn('absolute', className)}>
      <span
        className={cn(
          corner,
          'top-0 left-0 rounded-tl-lg border-t-3 border-l-3',
        )}
      />
      <span
        className={cn(
          corner,
          'top-0 right-0 rounded-tr-lg border-t-3 border-r-3',
        )}
      />
      <span
        className={cn(
          corner,
          'bottom-0 left-0 rounded-bl-lg border-b-3 border-l-3',
        )}
      />
      <span
        className={cn(
          corner,
          'right-0 bottom-0 rounded-br-lg border-r-3 border-b-3',
        )}
      />
    </span>
  )
}

/**
 * What the camera sees, with the frame to hold the code in and what is happening above it: the
 * camera starting, looking for a code, reading one, or why the last code was not a receipt. It
 * fills the box it is put in.
 */
export function CameraFeed({
  reading,
  paused = false,
  onProblem,
  shownProblems = ['camera'],
  phone = false,
}: {
  reading: ReceiptReading
  /** Stops reading frames, as while the code read is on screen. */
  paused?: boolean
  onProblem: (problem: CameraProblem) => void
  /** The problems told over the picture, by where their code came from. */
  shownProblems?: CodeSource[]
  /** The phone's full screen, where the title bar takes the top. */
  phone?: boolean
}) {
  const { t } = useTranslation()
  const { videoRef, state } = useQrCamera({
    onCode: (text) => void reading.read(text, 'camera'),
    onProblem,
    paused: paused || reading.busy,
  })
  const problem =
    reading.problem !== null && shownProblems.includes(reading.problem.source)
      ? reading.problem
      : null
  const status = reading.busy
    ? t('receipts.reading')
    : state === 'starting'
      ? t('receipts.camera.starting')
      : t('receipts.camera.looking')
  const top = phone ? 'top-17' : 'top-3'

  return (
    <>
      <video
        ref={videoRef}
        // Muted and inline: browsers play it without a tap, and an iPhone keeps it in the page.
        muted
        playsInline
        aria-hidden
        className="absolute inset-0 size-full object-cover"
      />
      {/* Over the video rather than hiding it: a browser may not lay out or play a hidden one. */}
      <span
        aria-hidden
        className={cn(
          'absolute inset-0 transition-opacity duration-200 motion-reduce:transition-none',
          phone ? 'bg-neutral-900' : 'bg-neutral-800',
          state !== 'starting' && 'opacity-0',
        )}
      />
      <ViewFinder
        className={cn(
          'top-1/2 left-1/2 -translate-1/2',
          phone ? 'size-36' : 'size-30',
        )}
      />
      {problem !== null ? (
        <ProblemBanner problem={problem} className={top} />
      ) : (
        !paused && (
          <p
            role="status"
            className={cn(
              'absolute left-1/2 -translate-x-1/2 rounded-full bg-neutral-950/75 px-3.5 py-1.5 text-[13px] whitespace-nowrap text-neutral-50',
              top,
            )}
          >
            {status}
          </p>
        )
      )}
    </>
  )
}

/** The amber note over the picture: the last code was not one the app records. */
function ProblemBanner({
  problem,
  className,
}: {
  problem: ReadingProblem
  className?: string
}) {
  const { t } = useTranslation()
  const { title, description } = readingMessage(problem, t)
  return (
    <div
      role="alert"
      className={cn(
        'absolute inset-x-3 flex items-start gap-2.5 rounded-[10px] bg-amber-50 px-3 py-2.5 text-[13px] text-amber-900 shadow-lg',
        className,
      )}
    >
      <TriangleAlert aria-hidden className="mt-0.5 size-4 flex-none" />
      <span>
        {title !== undefined && (
          <span className="block font-semibold">{title}</span>
        )}
        {description}
      </span>
    </div>
  )
}

/** Why the camera cannot be used, in the dark box where its picture would be. */
export function CameraUnavailable({
  problem,
  onRetry,
  onUseOther,
}: {
  problem: CameraProblem
  onRetry: () => void
  onUseOther: () => void
}) {
  const { t } = useTranslation()
  return (
    <div
      role="alert"
      className="absolute inset-0 flex flex-col items-center justify-center gap-1.5 p-6 text-center text-neutral-50"
    >
      <span className="mb-1 grid size-10 place-items-center rounded-full bg-white/10">
        <CameraOff aria-hidden className="size-5" />
      </span>
      <p className="font-semibold">{t(`receipts.camera.${problem}.title`)}</p>
      <p className="max-w-sm text-[13px] text-neutral-300">
        {t(`receipts.camera.${problem}.description`)}
      </p>
      <div className="mt-2.5 flex flex-wrap justify-center gap-2">
        <Button
          variant="outline"
          size="lg"
          className="border-white/25 bg-white/10 text-neutral-50 hover:bg-white/20 hover:text-neutral-50"
          onClick={onRetry}
        >
          {t('receipts.camera.tryAgain')}
        </Button>
        <Button
          size="lg"
          className="bg-neutral-50 text-neutral-900 hover:bg-neutral-200"
          onClick={onUseOther}
        >
          {t('receipts.camera.useOther')}
        </Button>
      </div>
    </div>
  )
}

/** Why the camera cannot be used, as a card above the other ways to read the code. */
export function CameraProblemCard({ problem }: { problem: CameraProblem }) {
  const { t } = useTranslation()
  return (
    <div
      role="alert"
      className="grid grid-cols-[2.5rem_minmax(0,1fr)] gap-x-3 rounded-2xl border bg-card px-4 py-3.5"
    >
      <span className="grid size-10 place-items-center rounded-full bg-muted text-foreground/70">
        <CameraOff aria-hidden className="size-4.5" />
      </span>
      <span>
        <span className="block font-semibold">
          {t(`receipts.camera.${problem}.title`)}
        </span>
        <span className="block text-[13px] text-foreground/70">
          {t(`receipts.camera.${problem}.description`)}
        </span>
      </span>
    </div>
  )
}

/** A problem with a pasted code or a picked photo, under the field it came from. */
function ProblemNote({ problem }: { problem: ReadingProblem }) {
  const { t } = useTranslation()
  const { title, description } = readingMessage(problem, t)
  return (
    <p role="alert" className="text-sm text-destructive">
      {title !== undefined && (
        <span className="block font-medium">{title}</span>
      )}
      {description}
    </p>
  )
}

/**
 * The code's text, pasted from a QR scanner app or the receipt's PDF. `id` lets a button outside
 * the form, in a dialog's footer, submit it.
 */
export function PasteForm({
  id,
  reading,
  rows = 4,
  children,
}: {
  id: string
  reading: ReceiptReading
  rows?: number
  /** The submit button, when it goes inside the form. */
  children?: ReactNode
}) {
  const { t } = useTranslation()
  const [text, setText] = useState('')
  const [empty, setEmpty] = useState(false)
  const ids = { field: useId(), hint: useId(), problem: useId() }
  const problem = reading.problem?.source === 'text' ? reading.problem : null
  const invalid = empty || problem !== null

  return (
    <form
      id={id}
      noValidate
      className="flex flex-col gap-1.5"
      onSubmit={(event) => {
        event.preventDefault()
        const blank = text.trim() === ''
        setEmpty(blank)
        if (blank) {
          reading.clearProblem()
        } else {
          void reading.read(text, 'text')
        }
      }}
    >
      <Label htmlFor={ids.field} className="leading-normal">
        {t('receipts.paste.label')}
      </Label>
      <Textarea
        id={ids.field}
        rows={rows}
        value={text}
        onChange={(event) => setText(event.target.value)}
        placeholder={t('receipts.paste.placeholder')}
        autoComplete="off"
        autoCapitalize="off"
        spellCheck={false}
        aria-invalid={invalid}
        aria-describedby={invalid ? `${ids.hint} ${ids.problem}` : ids.hint}
        // A code is one long line of fields: let it wrap anywhere rather than overflow.
        className="field-sizing-fixed resize-y rounded-[10px] font-mono text-[13px] break-all md:text-[13px]"
      />
      <p id={ids.hint} className="text-[13px] text-muted-foreground">
        {t('receipts.paste.hint')}
      </p>
      <div id={ids.problem} className="empty:hidden">
        {empty ? (
          <p role="alert" className="text-sm text-destructive">
            {t('receipts.paste.required')}
          </p>
        ) : (
          problem !== null && <ProblemNote problem={problem} />
        )}
      </div>
      {children}
    </form>
  )
}

/**
 * A photo of the code, picked from the device or taken with its camera app. It is read on the
 * device: only the code's text is sent.
 */
export function PhotoPicker({
  reading,
  hint,
}: {
  reading: ReceiptReading
  hint: string
}) {
  const { t } = useTranslation()
  const problem = reading.problem?.source === 'photo' ? reading.problem : null
  return (
    <div className="flex flex-col gap-1.5">
      <PhotoInput
        reading={reading}
        className="h-14 rounded-xl border border-dashed border-foreground/20 bg-muted/40 hover:bg-muted"
      >
        {reading.busy ? t('receipts.reading') : t('receipts.photo.pick')}
      </PhotoInput>
      <p className="text-[13px] text-muted-foreground">{hint}</p>
      {problem !== null && <ProblemNote problem={problem} />}
    </div>
  )
}

/** A label that looks like a button and opens the device's photo picker. */
export function PhotoInput({
  reading,
  className,
  children,
}: {
  reading: ReceiptReading
  className?: string
  children: ReactNode
}) {
  const id = useId()
  return (
    <label
      htmlFor={id}
      className={cn(
        'relative flex cursor-pointer items-center justify-center gap-2 font-medium transition-colors has-focus-visible:ring-3 has-focus-visible:ring-ring/50 has-disabled:cursor-default has-disabled:opacity-60',
        className,
      )}
    >
      <ImageIcon aria-hidden className="size-4.5" />
      {children}
      <input
        id={id}
        type="file"
        accept="image/*"
        className="sr-only"
        disabled={reading.busy}
        onChange={(event) => {
          const file = event.target.files?.[0]
          // Picking the same photo again must read it again.
          event.target.value = ''
          if (file !== undefined) {
            void reading.readPhoto(file)
          }
        }}
      />
    </label>
  )
}

export function OrSeparator() {
  const { t } = useTranslation()
  return (
    <div
      aria-hidden
      className="flex items-center gap-3 text-xs text-muted-foreground"
    >
      <span className="h-px flex-1 bg-border" />
      {t('receipts.or')}
      <span className="h-px flex-1 bg-border" />
    </div>
  )
}

/** The promise ADR-0019 makes: the person's own tax ID never leaves the device. */
export function PrivacyNote() {
  const { t } = useTranslation()
  return (
    <p className="flex items-start gap-2 rounded-[10px] bg-muted px-3 py-2.5 text-[13px] text-foreground/70">
      <ShieldCheck aria-hidden className="mt-0.5 size-4 flex-none" />
      {t('receipts.privacyNote')}
    </p>
  )
}
