import { FileText, FileUp, ShieldCheck } from 'lucide-react'
import { type DragEvent, useId, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, useNavigate } from 'react-router'
import type { Account } from '@/api/accounts'
import { useUploadStatement } from '@/api/imports'
import { Problem } from '@/components/imports/ImportParts'
import { Button } from '@/components/ui/button'
import { Label } from '@/components/ui/label'
import { NativeSelect, NativeSelectOption } from '@/components/ui/native-select'
import { useDemo } from '@/demo/mode'
import { isLanguage } from '@/i18n/language'
import { apiToday } from '@/lib/dates'
import { apiErrorMessage } from '@/lib/forms'
import {
  importPath,
  type ImportPageState,
  MAX_STATEMENT_BYTES,
} from '@/lib/imports'
import { cn } from '@/lib/utils'

/**
 * The first step of the design canvas: the account the statement is of, and the bank's file, which
 * only Continue sends.
 */
export function FileStep({
  accounts,
  accountId,
}: {
  /** The accounts a statement can go into. */
  accounts: Account[]
  /** The one of the page's address, which is not among `accounts` when it cannot take one. */
  accountId: string
}) {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const demo = useDemo()
  const upload = useUploadStatement()
  const [file, setFile] = useState<File | null>(null)
  const accountField = useId()
  const account = accounts.find(({ id }) => id === accountId)

  const pick = (picked: File) => {
    setFile(picked)
    upload.reset()
  }
  const refused =
    file !== null && file.size > MAX_STATEMENT_BYTES
      ? t('errors.importFileTooLarge')
      : file?.size === 0
        ? t('errors.importFileEmpty')
        : undefined

  const send = () => {
    if (file === null || account === undefined) {
      return
    }
    upload.mutate(
      { accountId: account.id, file },
      {
        onSuccess: ({ id }) => {
          const state: ImportPageState = { fileName: file.name }
          void navigate(importPath(account.id, id), { replace: true, state })
        },
      },
    )
  }

  return (
    <div className="grid items-start gap-5 lg:grid-cols-[minmax(0,1fr)_20rem]">
      <div className="flex flex-col gap-5 rounded-[14px] border bg-card p-4 sm:p-6">
        <div className="flex flex-col gap-2">
          <Label htmlFor={accountField}>{t('imports.file.into')}</Label>
          <NativeSelect
            id={accountField}
            className="w-full sm:max-w-sm"
            value={account?.id ?? ''}
            onChange={(event) =>
              void navigate(importPath(event.target.value), { replace: true })
            }
          >
            {account === undefined && (
              <NativeSelectOption value="" disabled>
                {t('transactions.form.pickAccount')}
              </NativeSelectOption>
            )}
            {accounts.map(({ id, name }) => (
              <NativeSelectOption key={id} value={id}>
                {name}
              </NativeSelectOption>
            ))}
          </NativeSelect>
        </div>
        <FileInput file={file} onPick={pick} />
        {demo && <ExampleStatement onPick={pick} />}
        {refused !== undefined && <Problem>{refused}</Problem>}
        {upload.isError && (
          <Problem>{apiErrorMessage(upload.error, t)}</Problem>
        )}
        <div className="flex flex-wrap justify-end gap-2">
          <Button asChild variant="outline" size="lg" className="h-10 px-4">
            <Link to="/accounts">{t('common.cancel')}</Link>
          </Button>
          <Button
            size="lg"
            className="h-10 px-4"
            disabled={
              file === null ||
              refused !== undefined ||
              account === undefined ||
              upload.isPending
            }
            onClick={send}
          >
            {upload.isPending
              ? t('imports.file.reading')
              : t('imports.continue')}
          </Button>
        </div>
      </div>
      <WhatHappens demo={demo} />
    </div>
  )
}

/** Where the file is dropped or picked, saying which one was. */
function FileInput({
  file,
  onPick,
}: {
  file: File | null
  onPick: (file: File) => void
}) {
  const { t } = useTranslation()
  const [dragging, setDragging] = useState(false)
  const hintId = useId()
  const Icon = file === null ? FileUp : FileText

  const onDrag = (event: DragEvent, over: boolean) => {
    // Without this the browser opens the dropped file instead of the page.
    event.preventDefault()
    setDragging(over)
  }

  return (
    <label
      onDragOver={(event) => onDrag(event, true)}
      onDragLeave={(event) => onDrag(event, false)}
      onDrop={(event) => {
        onDrag(event, false)
        const dropped = event.dataTransfer.files.item(0)
        if (dropped !== null) {
          onPick(dropped)
        }
      }}
      className={cn(
        'flex cursor-pointer flex-col items-center gap-1.5 rounded-xl border border-dashed px-4 py-10 text-center transition-colors focus-within:border-ring focus-within:ring-3 focus-within:ring-ring/50 hover:bg-muted/50',
        dragging && 'border-ring bg-muted',
      )}
    >
      <span className="mb-1.5 grid size-10 place-items-center rounded-[10px] bg-muted text-foreground/80">
        <Icon aria-hidden className="size-5" />
      </span>
      <span className="font-semibold wrap-anywhere">
        {file === null ? t('imports.file.drop') : file.name}
      </span>
      <span className="font-medium underline underline-offset-4">
        {file === null ? t('imports.file.choose') : t('imports.chooseAnother')}
      </span>
      <span id={hintId} className="mt-1 text-[13px] text-muted-foreground">
        {t('imports.file.limits')}
      </span>
      <input
        type="file"
        accept=".csv,text/csv"
        aria-describedby={hintId}
        className="sr-only"
        onChange={(event) => {
          const picked = event.target.files?.item(0)
          if (picked) {
            onPick(picked)
          }
          // So that picking the same file again, corrected meanwhile, counts as a change.
          event.target.value = ''
        }}
      />
    </label>
  )
}

/** The demo has a statement to try: hardly anybody opens it with one at hand. */
function ExampleStatement({ onPick }: { onPick: (file: File) => void }) {
  const { t, i18n } = useTranslation()
  const pickExample = async () => {
    const { exampleStatement } = await import('@/demo/exampleStatement')
    const language = i18n.language
    onPick(exampleStatement(isLanguage(language) ? language : 'en', apiToday()))
  }
  return (
    <p className="text-center text-[13px] text-muted-foreground">
      {t('imports.file.noFile')}{' '}
      <button
        type="button"
        onClick={() => void pickExample()}
        className="rounded-sm font-medium text-foreground underline underline-offset-4 outline-none focus-visible:ring-3 focus-visible:ring-ring/50"
      >
        {t('imports.file.example')}
      </button>
    </p>
  )
}

function WhatHappens({ demo }: { demo: boolean }) {
  const { t } = useTranslation()
  const titleId = useId()
  return (
    <aside
      aria-labelledby={titleId}
      className="flex flex-col gap-3 rounded-[14px] border bg-card p-4 sm:p-5"
    >
      <h2 id={titleId} className="flex items-center gap-2 font-semibold">
        <ShieldCheck aria-hidden className="size-4 text-foreground/70" />
        {t('imports.happens.title')}
      </h2>
      <ul className="flex list-disc flex-col gap-2 pl-4 text-[13px] text-foreground/75">
        <li>{t('imports.happens.read')}</li>
        <li>
          {demo ? t('imports.happens.demo') : t('imports.happens.deleted')}
        </li>
        <li>{t('imports.happens.nextMonth')}</li>
      </ul>
    </aside>
  )
}
