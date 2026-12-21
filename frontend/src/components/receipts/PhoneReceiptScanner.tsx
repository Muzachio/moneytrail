import { Camera, ClipboardPaste, ShieldCheck, Tag, X } from 'lucide-react'
import { createElement, useId, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, useNavigate } from 'react-router'
import {
  draftRecordedSince,
  type ScannedReceipt,
  useCreateReceipt,
} from '@/api/invoices'
import { ApiError } from '@/api/problem'
import { LoadFailed, Loading } from '@/components/QueryState'
import { AlreadyRecorded } from '@/components/receipts/ReceiptDraftParts'
import {
  CameraFeed,
  CameraProblemCard,
  OrSeparator,
  PasteForm,
  PhotoInput,
  PhotoPicker,
} from '@/components/receipts/ScanParts'
import { useReceiptReading } from '@/components/receipts/useReceiptReading'
import { useLedgerNames } from '@/components/transactions/useLedgerNames'
import { Button } from '@/components/ui/button'
import { NativeSelect, NativeSelectOption } from '@/components/ui/native-select'
import {
  Sheet,
  SheetClose,
  SheetContent,
  SheetTitle,
} from '@/components/ui/sheet'
import type { CameraProblem } from '@/lib/camera'
import { categoryIcon } from '@/lib/categories'
import { formatDay } from '@/lib/dates'
import { returnFocus } from '@/lib/focus'
import { apiErrorMessage } from '@/lib/forms'
import { formatMoney } from '@/lib/money'
import { savedReceiptLocation } from '@/lib/receipts'
import { cn } from '@/lib/utils'

/**
 * Scanning a receipt on a phone, as in the design canvas' "Scan a receipt, phone": the camera
 * fills the screen, and a receipt from a shop the person named before is saved from the sheet
 * that comes up, in two taps. Without a camera, or by choice, the code's text or a photo of it.
 */
export function PhoneReceiptScanner({
  open,
  onOpenChange,
  onEdit,
  returnFocusTo,
}: {
  open: boolean
  onOpenChange: (open: boolean) => void
  /** Opens the transaction dialog with the receipt read, to change what it was filled in with. */
  onEdit: (receipt: ScannedReceipt) => void
  returnFocusTo?: HTMLElement | null
}) {
  return (
    <Sheet open={open} onOpenChange={onOpenChange}>
      <SheetContent
        side="bottom"
        showCloseButton={false}
        aria-describedby={undefined}
        className="h-svh gap-0 overflow-hidden border-0 bg-neutral-900 p-0 text-neutral-50"
        onCloseAutoFocus={(event) => returnFocus(event, returnFocusTo)}
      >
        {/* Inside the content: each opening starts with the camera and a new Idempotency-Key. */}
        <PhoneScan onEdit={onEdit} onClose={() => onOpenChange(false)} />
      </SheetContent>
    </Sheet>
  )
}

function PhoneScan({
  onEdit,
  onClose,
}: {
  onEdit: (receipt: ScannedReceipt) => void
  onClose: () => void
}) {
  const { t } = useTranslation()
  const [mode, setMode] = useState<'camera' | 'paste'>('camera')
  const [cameraProblem, setCameraProblem] = useState<CameraProblem | null>(null)
  const [read, setRead] = useState<ScannedReceipt | null>(null)
  // One key for as long as the scanner is open: a second tap on Add saves the receipt once.
  const [idempotencyKey] = useState(() => crypto.randomUUID())
  const reading = useReceiptReading((receipt) => {
    // A shop never saved before has no name or category to offer: the form asks for them.
    const known =
      receipt.draft.recorded !== undefined ||
      receipt.draft.categoryId !== undefined
    if (known) {
      setRead(receipt)
    } else {
      onEdit(receipt)
    }
  })
  const pasteForm = useId()
  const sheet = read !== null && (
    <ReadSheet
      receipt={read}
      idempotencyKey={idempotencyKey}
      onChange={setRead}
      onEdit={() => onEdit(read)}
      onScanAnother={() => {
        reading.clearProblem()
        setRead(null)
      }}
      onClose={onClose}
    />
  )

  if (mode === 'camera' && cameraProblem === null) {
    return (
      <div className="relative min-h-0 flex-1">
        <CameraFeed
          reading={reading}
          paused={read !== null}
          onProblem={setCameraProblem}
          shownProblems={['camera', 'photo']}
          phone
        />
        <TitleBar dark />
        {read === null && (
          <div className="absolute inset-x-4 bottom-[calc(2rem+env(safe-area-inset-bottom))] flex flex-col gap-3">
            <p className="text-center text-[13px] text-neutral-300">
              {t('receipts.camera.phoneHint')}
            </p>
            <div className="grid grid-cols-2 gap-2">
              <Button
                variant="outline"
                className={darkButton}
                onClick={() => {
                  reading.clearProblem()
                  setMode('paste')
                }}
              >
                <ClipboardPaste aria-hidden className="size-4.5" />
                {t('receipts.paste.phone')}
              </Button>
              <PhotoInput reading={reading} className={darkButton}>
                {t('receipts.photo.phone')}
              </PhotoInput>
            </div>
          </div>
        )}
        {sheet}
      </div>
    )
  }

  return (
    <div className="relative flex min-h-0 flex-1 flex-col bg-background text-foreground">
      <TitleBar />
      <div className="flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto px-4 pt-1 pb-[calc(1.5rem+env(safe-area-inset-bottom))]">
        {cameraProblem !== null && (
          <CameraProblemCard problem={cameraProblem} />
        )}
        <PasteForm id={pasteForm} reading={reading} rows={5}>
          <Button
            type="submit"
            size="lg"
            className="mt-1 h-12 rounded-xl"
            disabled={reading.busy}
          >
            {t('receipts.paste.read')}
          </Button>
        </PasteForm>
        <OrSeparator />
        <PhotoPicker reading={reading} hint={t('receipts.photo.phoneHint')} />
        <Button
          variant="outline"
          size="lg"
          className="h-12 rounded-xl"
          onClick={() => {
            reading.clearProblem()
            setCameraProblem(null)
            setMode('camera')
          }}
        >
          <Camera aria-hidden className="size-4.5" />
          {cameraProblem === null
            ? t('receipts.camera.use')
            : t('receipts.camera.tryAgain')}
        </Button>
      </div>
      {sheet}
    </div>
  )
}

const darkButton =
  'h-12 rounded-xl border-white/25 bg-white/10 text-neutral-50 hover:bg-white/20 hover:text-neutral-50'

/** The scanner's title, with the button that closes it, over the camera or on the page. */
function TitleBar({ dark = false }: { dark?: boolean }) {
  const { t } = useTranslation()
  return (
    <div
      className={cn(
        'grid grid-cols-[2.75rem_minmax(0,1fr)_2.75rem] items-center px-2 pt-[calc(0.625rem+env(safe-area-inset-top))] pb-2.5',
        dark && 'absolute inset-x-0 top-0',
      )}
    >
      <SheetClose asChild>
        <Button
          variant="ghost"
          size="icon"
          className={cn(
            'size-11 rounded-full',
            dark && 'text-neutral-50 hover:bg-white/10 hover:text-neutral-50',
          )}
        >
          <X aria-hidden className="size-5.5" />
          <span className="sr-only">{t('common.close')}</span>
        </Button>
      </SheetClose>
      <SheetTitle
        className={cn(
          'text-center text-[17px] font-semibold',
          dark ? 'text-neutral-50' : 'text-foreground',
        )}
      >
        {t('receipts.scan')}
      </SheetTitle>
    </div>
  )
}

/**
 * What was read, in a sheet over the camera: the shop as the person named it, the amount and the
 * account to pay from, saved as it is or changed in the transaction dialog. A receipt recorded
 * already says so, with the way to its transaction.
 */
function ReadSheet({
  receipt,
  idempotencyKey,
  onChange,
  onEdit,
  onScanAnother,
  onClose,
}: {
  receipt: ScannedReceipt
  idempotencyKey: string
  /** The same receipt read again after a save refused it as recorded already. */
  onChange: (receipt: ScannedReceipt) => void
  onEdit: () => void
  onScanAnother: () => void
  onClose: () => void
}) {
  const { t } = useTranslation()
  const { draft } = receipt
  return (
    <>
      <div aria-hidden className="absolute inset-0 bg-black/35" />
      <section
        aria-label={t('receipts.read.label')}
        className="absolute inset-x-0 bottom-0 flex flex-col gap-3.5 rounded-t-[20px] bg-background px-5 pt-2 pb-[calc(1.75rem+env(safe-area-inset-bottom))] text-foreground"
      >
        <span aria-hidden className="mx-auto h-1 w-9 rounded-full bg-border" />
        {draft.recorded === undefined ? (
          <QuickSave
            receipt={receipt}
            idempotencyKey={idempotencyKey}
            onChange={onChange}
            onEdit={onEdit}
            onClose={onClose}
          />
        ) : (
          <>
            <AlreadyRecorded recording={draft.recorded} short />
            <div className="flex flex-col gap-2">
              <Button asChild size="lg" className="h-12 rounded-xl">
                <Link
                  to={`/transactions/${draft.recorded.transactionId}`}
                  onClick={onClose}
                >
                  {t('receipts.already.open')}
                </Link>
              </Button>
              <Button
                variant="outline"
                size="lg"
                className="h-12 rounded-xl"
                onClick={onScanAnother}
              >
                {t('receipts.already.another')}
              </Button>
            </div>
          </>
        )}
      </section>
    </>
  )
}

function QuickSave({
  receipt,
  idempotencyKey,
  onChange,
  onEdit,
  onClose,
}: {
  receipt: ScannedReceipt
  idempotencyKey: string
  onChange: (receipt: ScannedReceipt) => void
  onEdit: () => void
  onClose: () => void
}) {
  const { t, i18n } = useTranslation()
  const language = i18n.resolvedLanguage ?? 'en'
  const navigate = useNavigate()
  const names = useLedgerNames()
  const save = useCreateReceipt(idempotencyKey)
  const [problem, setProblem] = useState<string | null>(null)
  const selectId = useId()
  const { draft, qrCode } = receipt
  const accounts = (names.accounts.data ?? []).filter(
    (account) => !account.archived,
  )
  const [chosen, setChosen] = useState<string | null>(null)
  const accountId = chosen ?? accounts[0]?.id ?? ''

  if (names.isPending) {
    return <Loading>{t('transactions.form.loading')}</Loading>
  }
  if (names.isError) {
    return (
      <LoadFailed onRetry={names.refetch}>
        {t('transactions.form.loadFailed')}
      </LoadFailed>
    )
  }

  const category = names.category(draft.categoryId)
  const income = draft.type === 'INCOME'
  const amount = formatMoney(
    {
      ...draft.amount,
      amountMinor: income
        ? draft.amount.amountMinor
        : -draft.amount.amountMinor,
    },
    language,
    { signed: true },
  )

  const submit = async () => {
    setProblem(null)
    try {
      const saved = await save.mutateAsync({
        qrCode,
        accountId,
        categoryId: draft.categoryId ?? '',
        description: draft.description,
      })
      onClose()
      void navigate(savedReceiptLocation(saved, draft.occurredOn))
    } catch (error) {
      if (
        error instanceof ApiError &&
        error.code === 'receipt_already_recorded'
      ) {
        const again = await draftRecordedSince(qrCode)
        if (again !== undefined) {
          onChange(again)
          return
        }
      }
      setProblem(apiErrorMessage(error, t))
    }
  }

  return (
    <>
      <div className="grid grid-cols-[2.5rem_minmax(0,1fr)_auto] items-center gap-x-3">
        <span className="grid size-10 place-items-center rounded-full bg-muted text-foreground/75">
          {createElement(
            category === undefined ? Tag : categoryIcon(category),
            {
              'aria-hidden': true,
              className: 'size-4.5',
            },
          )}
        </span>
        <span className="min-w-0">
          <span className="block truncate font-semibold">
            {draft.description}
          </span>
          <span className="block truncate text-[13px] text-muted-foreground">
            {income
              ? names.categoryName(draft.categoryId)
              : t('receipts.read.remembered', {
                  category: names.categoryName(draft.categoryId),
                })}
          </span>
        </span>
        <span
          className={cn(
            'text-xl font-semibold tracking-tight whitespace-nowrap tabular-nums',
            income && 'text-income-text',
          )}
        >
          {amount}
        </span>
      </div>
      <dl className="grid grid-cols-2 gap-x-3 gap-y-2.5 rounded-xl border px-3.5 py-3">
        <div>
          <dt className="text-xs text-muted-foreground">
            {t('receipts.read.date')}
          </dt>
          <dd className="font-medium">
            {formatDay(draft.occurredOn, language, {
              weekday: 'short',
              day: 'numeric',
              month: 'short',
            })}
          </dd>
        </div>
        <div>
          <dt className="text-xs text-muted-foreground">
            {t('receipts.read.tax')}
          </dt>
          <dd className="font-medium tabular-nums">
            {formatMoney(draft.tax, language)}
          </dd>
        </div>
        <div>
          <dt className="text-xs text-muted-foreground">
            {t('receipts.read.document')}
          </dt>
          <dd className="font-medium wrap-break-word">{draft.documentId}</dd>
        </div>
        <div className="min-w-0">
          <dt className="text-xs text-muted-foreground">
            <label htmlFor={selectId}>
              {income
                ? t('transactions.form.receivedIn')
                : t('transactions.form.paidFrom')}
            </label>
          </dt>
          <dd>
            <NativeSelect
              id={selectId}
              value={accountId}
              onChange={(event) => setChosen(event.target.value)}
              className="w-full"
            >
              {accounts.map((account) => (
                <NativeSelectOption key={account.id} value={account.id}>
                  {account.name}
                </NativeSelectOption>
              ))}
            </NativeSelect>
          </dd>
        </div>
      </dl>
      {problem !== null && (
        <p role="alert" className="text-sm text-destructive">
          {problem}
        </p>
      )}
      <div className="flex flex-col gap-2">
        <Button
          size="lg"
          className="h-12 rounded-xl"
          disabled={save.isPending || accountId === ''}
          onClick={() => void submit()}
        >
          {income
            ? t('transactions.form.submit.INCOME')
            : t('transactions.form.submit.EXPENSE')}
        </Button>
        <Button
          variant="outline"
          size="lg"
          className="h-12 rounded-xl"
          onClick={onEdit}
        >
          {t('receipts.read.change')}
        </Button>
      </div>
      <p className="flex items-center justify-center gap-1.5 text-xs text-muted-foreground">
        <ShieldCheck aria-hidden className="size-3.5" />
        {t('receipts.taxIdRemoved')}
      </p>
    </>
  )
}
