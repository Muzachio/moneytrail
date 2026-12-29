import { ArrowLeft } from 'lucide-react'
import { type ReactNode, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, useLocation, useNavigate, useParams } from 'react-router'
import { useAccounts } from '@/api/accounts'
import {
  type StatementImport,
  useConfirmImport,
  useDiscardImport,
  useImport,
} from '@/api/imports'
import { ApiError } from '@/api/problem'
import { ColumnsStep } from '@/components/imports/ColumnsStep'
import { FileStep } from '@/components/imports/FileStep'
import {
  RecordedImport,
  RecordingImport,
} from '@/components/imports/ImportOutcome'
import {
  type ImportStep,
  Problem,
  Stepper,
} from '@/components/imports/ImportParts'
import { ReviewStep } from '@/components/imports/ReviewStep'
import { LoadFailed, Loading } from '@/components/QueryState'
import { useLedgerNames } from '@/components/transactions/useLedgerNames'
import { Button } from '@/components/ui/button'
import { apiErrorMessage } from '@/lib/forms'
import {
  importPath,
  type ImportPageState,
  latestMonth,
  type RowChanges,
  statementAccounts,
} from '@/lib/imports'

/** The page of the design canvas' "Import a statement", at one of its steps. */
function ImportLayout({
  step,
  accountName,
  children,
}: {
  /** Left out while it is not known. */
  step?: ImportStep
  accountName?: string
  children: ReactNode
}) {
  const { t } = useTranslation()
  return (
    <div className="flex flex-col gap-5">
      <Link
        to="/accounts"
        className="inline-flex items-center gap-1.5 self-start rounded-md text-sm font-medium text-foreground/75 underline-offset-4 outline-none hover:underline focus-visible:ring-3 focus-visible:ring-ring/50"
      >
        <ArrowLeft aria-hidden className="size-4" />
        {t('accounts.title')}
      </Link>
      <div>
        <h1 className="font-heading text-[1.75rem] leading-tight font-semibold tracking-tight">
          {t('imports.title')}
        </h1>
        <p className="mt-1 text-muted-foreground">
          {accountName === undefined
            ? t('imports.lead')
            : t('imports.leadInto', { account: accountName })}
        </p>
      </div>
      {step !== undefined && <Stepper current={step} />}
      {children}
    </div>
  )
}

/** Importing a bank's statement into an account (#148), before its file is uploaded. */
export function NewStatementPage() {
  const { t } = useTranslation()
  const { accountId = '' } = useParams()
  const accounts = useAccounts()

  if (accounts.data === undefined) {
    return (
      <ImportLayout>
        {accounts.isError ? (
          <LoadFailed onRetry={() => void accounts.refetch()}>
            {t('accounts.loadFailed')}
          </LoadFailed>
        ) : (
          <Loading>{t('accounts.loading')}</Loading>
        )}
      </ImportLayout>
    )
  }
  const usable = statementAccounts(accounts.data)
  if (usable.length === 0) {
    return (
      <ImportLayout>
        <Nothing
          title={t('imports.noAccounts.title')}
          text={t('imports.noAccounts.text')}
          action={
            <Link to="/accounts">
              {t('transactions.form.noAccounts.action')}
            </Link>
          }
        />
      </ImportLayout>
    )
  }
  return (
    <ImportLayout
      step="file"
      accountName={usable.find(({ id }) => id === accountId)?.name}
    >
      <FileStep accounts={usable} accountId={accountId} />
    </ImportLayout>
  )
}

/**
 * An import once its file is uploaded, at its own address: a reload, or a link from one of its
 * transactions, opens it where it stands.
 */
export function ImportStatementPage() {
  const { t } = useTranslation()
  const { accountId = '', importId = '' } = useParams()
  const statement = useImport(importId)
  const names = useLedgerNames()
  const { month } = (useLocation().state as ImportPageState) ?? {}

  if (statement.data === undefined || names.isPending || names.isError) {
    if (statement.error instanceof ApiError && statement.error.status === 404) {
      return (
        <ImportLayout>
          <Nothing
            title={t('imports.gone.title')}
            text={t('imports.gone.text')}
            action={
              <Link to={importPath(accountId)}>
                {t('imports.done.another')}
              </Link>
            }
          />
        </ImportLayout>
      )
    }
    return (
      <ImportLayout>
        {statement.isError || names.isError ? (
          <LoadFailed
            onRetry={() => {
              void statement.refetch()
              names.refetch()
            }}
          >
            {t('imports.loadFailed')}
          </LoadFailed>
        ) : (
          <Loading>{t('imports.loading')}</Loading>
        )}
      </ImportLayout>
    )
  }

  const { status, report } = statement.data
  const accountName = names.accountName(statement.data.accountId)
  if (status === 'RECORDING') {
    return (
      <ImportLayout step="done" accountName={accountName}>
        <RecordingImport />
      </ImportLayout>
    )
  }
  if (report !== undefined) {
    return (
      <ImportLayout step="done" accountName={accountName}>
        <RecordedImport
          statement={statement.data}
          report={report}
          accountName={accountName}
          month={month}
        />
      </ImportLayout>
    )
  }
  return (
    <WaitingImport
      // Its own for each import, so that one never starts from what was said about another.
      key={importId}
      statement={statement.data}
      accountName={accountName}
      names={names}
    />
  )
}

/** An import nobody confirmed yet, or one that failed: its columns, then its rows. */
function WaitingImport({
  statement,
  accountName,
  names,
}: {
  statement: StatementImport
  accountName: string
  names: ReturnType<typeof useLedgerNames>
}) {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const state = useLocation().state as ImportPageState
  const confirm = useConfirmImport(statement.id)
  const discard = useDiscardImport(statement.id)
  // A file whose columns the account remembers goes straight to the review.
  const [step, setStep] = useState<'columns' | 'review'>(
    statement.rows === undefined ? 'columns' : 'review',
  )
  const [changes, setChanges] = useState<RowChanges>({})
  const { id, accountId, file, rows } = statement

  const leave = (to: string) =>
    discard.mutate(undefined, {
      onSuccess: () => void navigate(to, { replace: true }),
    })
  const footer = (
    <Button
      variant="ghost"
      size="lg"
      className="h-10 text-destructive hover:text-destructive"
      disabled={discard.isPending || confirm.isPending}
      onClick={() => leave('/accounts')}
    >
      {t('imports.discard')}
    </Button>
  )

  return (
    <ImportLayout step={step} accountName={accountName}>
      {discard.isError && (
        <Problem>
          {t('imports.discardFailed')} {apiErrorMessage(discard.error, t)}
        </Problem>
      )}
      {step === 'review' && rows !== undefined ? (
        <ReviewStep
          statement={statement}
          rows={rows}
          accounts={names.accounts.data ?? []}
          categories={names.categories.data ?? []}
          changes={changes}
          footer={footer}
          confirming={confirm.isPending}
          error={confirm.error}
          onChange={setChanges}
          onBack={() => setStep('columns')}
          onConfirm={(choices, confirmed) => {
            // Before the request: once it is answered, the rows are not on the page any more.
            const next: ImportPageState = {
              ...state,
              month: latestMonth(confirmed),
            }
            void navigate(importPath(accountId, id), {
              replace: true,
              state: next,
            })
            confirm.mutate(choices)
          }}
        />
      ) : (
        file !== undefined && (
          <ColumnsStep
            statement={statement}
            file={file}
            fileName={state?.fileName}
            footer={footer}
            onRemap={() => setChanges({})}
            onChooseAnother={() => leave(importPath(accountId))}
            onContinue={() => setStep('review')}
          />
        )
      )}
    </ImportLayout>
  )
}

function Nothing({
  title,
  text,
  action,
}: {
  title: string
  text: string
  action: ReactNode
}) {
  return (
    <section className="flex flex-col items-start gap-2 rounded-xl border bg-card p-6">
      <h2 className="text-lg font-semibold">{title}</h2>
      <p className="text-muted-foreground">{text}</p>
      <Button asChild size="lg" className="mt-2 h-10 px-4">
        {action}
      </Button>
    </section>
  )
}
