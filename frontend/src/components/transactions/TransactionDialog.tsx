import { zodResolver } from '@hookform/resolvers/zod'
import { useQueryClient } from '@tanstack/react-query'
import {
  ArrowRight,
  Info,
  Landmark,
  Plus,
  ScanLine,
  ShieldCheck,
} from 'lucide-react'
import { type ReactNode, useId, useState } from 'react'
import {
  Controller,
  useForm,
  type UseFormRegister,
  useWatch,
} from 'react-hook-form'
import { useTranslation } from 'react-i18next'
import { Link, useNavigate } from 'react-router'
import { z } from 'zod'
import { accountsKey, type Account } from '@/api/accounts'
import {
  type Category,
  type CategoryKind,
  useCreateCategory,
} from '@/api/categories'
import {
  draftRecordedSince,
  type NewReceipt,
  type Receipt,
  type ScannedReceipt,
  useCreateReceipt,
} from '@/api/invoices'
import { ApiError } from '@/api/problem'
import {
  type NewTransaction,
  type Transaction,
  type TransactionType,
  transactionsKey,
  useCreateTransaction,
  useReverseTransaction,
} from '@/api/transactions'
import { FormError } from '@/components/FormError'
import { NameDialog } from '@/components/NameDialog'
import { LoadFailed, Loading } from '@/components/QueryState'
import {
  AlreadyRecorded,
  ReceiptSummary,
} from '@/components/receipts/ReceiptDraftParts'
import { ScanReceiptPanel } from '@/components/receipts/ScanReceiptPanel'
import { useLedgerNames } from '@/components/transactions/useLedgerNames'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogClose,
  DialogContent,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import {
  Field,
  FieldError,
  FieldLabel,
  FieldLegend,
  FieldSet,
} from '@/components/ui/field'
import { Input } from '@/components/ui/input'
import {
  InputGroup,
  InputGroupAddon,
  InputGroupInput,
} from '@/components/ui/input-group'
import { NativeSelect, NativeSelectOption } from '@/components/ui/native-select'
import { CURRENCY } from '@/lib/accounts'
import {
  categoryIcon,
  categoryName,
  defaultIcon,
  naming,
} from '@/lib/categories'
import { isDay, today } from '@/lib/dates'
import { returnFocus } from '@/lib/focus'
import { apiErrorMessage, moneyInputMessage } from '@/lib/forms'
import {
  currencyLayout,
  formatMoney,
  moneyInputText,
  parseMoneyInput,
} from '@/lib/money'
import { formatTaxId } from '@/lib/receiptQr'
import { rememberedName, savedReceiptLocation } from '@/lib/receipts'
import {
  asNewTransaction,
  sameTransaction,
  transactionTypes,
} from '@/lib/transactions'
import { cn } from '@/lib/utils'
import { i18n } from '@/i18n/i18n'

/** `TransactionDescription` in the spec allows 1 to 200 characters. */
const DESCRIPTION_MAX_LENGTH = 200

type TransactionDialogProps = {
  open: boolean
  onOpenChange: (open: boolean) => void
  /** The transaction to edit, which fills the form in; a new transaction when absent. */
  editing?: Transaction
  /** Gets what was saved: the new transaction, or the correction that replaced `editing`. */
  onSaved?: (saved: Transaction) => void
  /** The button that opened the dialog, which gets the focus back when it closes. */
  returnFocusTo?: HTMLElement | null
  /**
   * Where a new transaction starts instead of its empty form: scanning a receipt, or the draft of a
   * receipt read already (the phone's scanner, "Change the details").
   */
  start?: 'scan' | ScannedReceipt
}

/**
 * The new-transaction dialog of the design canvas, for an expense, an income or a transfer, typed
 * or from a scanned receipt. Opened with a transaction to edit, it starts filled in and saves the
 * edit as a reversal of the transaction plus its correction, in one request.
 */
export function TransactionDialog({
  open,
  onOpenChange,
  editing,
  onSaved,
  returnFocusTo,
  start,
}: TransactionDialogProps) {
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent
        aria-describedby={undefined}
        className="flex max-h-[calc(100svh-2rem)] flex-col gap-0 p-0 sm:max-w-130"
        onCloseAutoFocus={(event) => returnFocus(event, returnFocusTo)}
      >
        {/* Inside the content, so each opening starts again: its first step, a new form and a new
            Idempotency-Key. */}
        <DialogSteps
          editing={editing}
          start={start}
          onSaved={(saved) => {
            onSaved?.(saved)
            onOpenChange(false)
          }}
          onClose={() => onOpenChange(false)}
        />
      </DialogContent>
    </Dialog>
  )
}

/** The form typed by hand, the receipt being scanned, or the form filled in from its draft. */
type Step =
  | { name: 'form' }
  | { name: 'scan' }
  | { name: 'receipt'; receipt: ScannedReceipt }

function firstStep(start: TransactionDialogProps['start']): Step {
  if (start === undefined) {
    return { name: 'form' }
  }
  return start === 'scan'
    ? { name: 'scan' }
    : { name: 'receipt', receipt: start }
}

function DialogSteps({
  editing,
  start,
  onSaved,
  onClose,
}: {
  editing: Transaction | undefined
  start: TransactionDialogProps['start']
  onSaved: (saved: Transaction) => void
  onClose: () => void
}) {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const [step, setStep] = useState<Step>(() => firstStep(start))
  // One key for as long as the dialog is open, whichever form saves: whatever is retried, changed
  // or scanned again after a failure, the API records it at most once (useMoneyMutation,
  // `idempotencyKey`).
  const [idempotencyKey] = useState(() => crypto.randomUUID())

  const title =
    step.name === 'scan'
      ? t('receipts.scan')
      : step.name === 'receipt'
        ? step.receipt.draft.type === 'INCOME'
          ? t('receipts.form.title.INCOME')
          : t('receipts.form.title.EXPENSE')
        : editing === undefined
          ? t('transactions.form.newTitle')
          : t('transactions.form.editTitle')

  return (
    <>
      <DialogHeader className="flex-row flex-wrap items-center gap-x-3 gap-y-2 px-6 pt-5 pr-14 pb-1">
        <DialogTitle className="text-lg font-semibold">{title}</DialogTitle>
        {step.name === 'form' && editing === undefined && (
          <Button
            variant="outline"
            className="ml-auto"
            onClick={() => setStep({ name: 'scan' })}
          >
            <ScanLine aria-hidden />
            {t('receipts.scan')}
          </Button>
        )}
      </DialogHeader>
      {step.name === 'scan' ? (
        <ScanReceiptPanel
          onRead={(receipt) => setStep({ name: 'receipt', receipt })}
          onByHand={() => setStep({ name: 'form' })}
        />
      ) : (
        <TransactionForm
          // Another receipt is another draft to start from.
          key={step.name === 'receipt' ? step.receipt.qrCode : 'form'}
          editing={editing}
          receipt={
            step.name === 'receipt'
              ? {
                  scanned: step.receipt,
                  onChange: (receipt) => setStep({ name: 'receipt', receipt }),
                  onScanAgain: () => setStep({ name: 'scan' }),
                  onSaved: (saved, occurredOn) => {
                    onClose()
                    void navigate(savedReceiptLocation(saved, occurredOn))
                  },
                }
              : undefined
          }
          idempotencyKey={idempotencyKey}
          onSaved={onSaved}
          onClose={onClose}
        />
      )}
    </>
  )
}

/** What the form needs to make a transaction from a scanned receipt. */
type ReceiptForForm = {
  scanned: ScannedReceipt
  /** The same receipt read again, which says now that it is already recorded. */
  onChange: (receipt: ScannedReceipt) => void
  onScanAgain: () => void
  /** Gets the stored receipt, and the day the transaction was saved on. */
  onSaved: (saved: Receipt, occurredOn: string) => void
}

const formSchema = z.object({
  type: z.enum(transactionTypes),
  amount: z.string(),
  description: z.string(),
  // One per kind, so switching from expense to income and back keeps each choice.
  expenseCategoryId: z.string(),
  incomeCategoryId: z.string(),
  accountId: z.string(),
  fromAccountId: z.string(),
  toAccountId: z.string(),
  occurredOn: z.string(),
})

type FormValues = z.input<typeof formSchema>
type FormField = keyof FormValues

function categoryField(type: TransactionType) {
  return type === 'INCOME' ? 'incomeCategoryId' : 'expenseCategoryId'
}

function categoryKind(type: TransactionType): CategoryKind {
  return type === 'INCOME' ? 'INCOME' : 'EXPENSE'
}

/**
 * What the form holds, checked as a whole so that every problem shows at once, and turned into the
 * body of `POST /v1/transactions`. Messages are looked up as the form is checked, so they come out
 * in the language the person is using then.
 */
const transactionSchema = formSchema.transform(
  (values, context): NewTransaction => {
    let valid = true
    const problem = (path: FormField, message: string) => {
      valid = false
      context.addIssue({ code: 'custom', path: [path], message })
    }

    const amount = parseMoneyInput(values.amount, CURRENCY)
    if (!amount.ok) {
      problem(
        'amount',
        amount.error === 'empty'
          ? i18n.t('transactions.form.amountRequired')
          : moneyInputMessage(amount.error, CURRENCY),
      )
    } else if (amount.amountMinor === 0) {
      problem('amount', i18n.t('transactions.form.amountZero'))
    }

    const description = values.description.trim()
    if (description === '') {
      problem('description', i18n.t('transactions.form.descriptionRequired'))
    } else if (description.length > DESCRIPTION_MAX_LENGTH) {
      problem(
        'description',
        i18n.t('transactions.form.descriptionTooLong', {
          max: DESCRIPTION_MAX_LENGTH,
        }),
      )
    }

    if (!isDay(values.occurredOn)) {
      problem('occurredOn', i18n.t('transactions.form.dateRequired'))
    }

    const pickAccount = i18n.t('transactions.form.pickAccount')
    if (values.type === 'TRANSFER') {
      if (values.fromAccountId === '') {
        problem('fromAccountId', pickAccount)
      }
      if (values.toAccountId === '') {
        problem('toAccountId', pickAccount)
      } else if (values.toAccountId === values.fromAccountId) {
        problem('toAccountId', i18n.t('transactions.form.sameAccount'))
      }
    } else {
      if (values[categoryField(values.type)] === '') {
        problem(
          categoryField(values.type),
          i18n.t('transactions.form.pickCategory'),
        )
      }
      if (values.accountId === '') {
        problem('accountId', pickAccount)
      }
    }

    if (!valid || !amount.ok) {
      return z.NEVER
    }
    const common = {
      type: values.type,
      amount: { amountMinor: amount.amountMinor, currency: CURRENCY },
      occurredOn: values.occurredOn,
      description,
    }
    return values.type === 'TRANSFER'
      ? {
          ...common,
          fromAccountId: values.fromAccountId,
          toAccountId: values.toAccountId,
        }
      : {
          ...common,
          categoryId: values[categoryField(values.type)],
          accountId: values.accountId,
        }
  },
)

type FormProps = {
  editing: Transaction | undefined
  receipt: ReceiptForForm | undefined
  idempotencyKey: string
  onSaved: (saved: Transaction) => void
  onClose: () => void
}

function TransactionForm({
  editing,
  receipt,
  idempotencyKey,
  onSaved,
  onClose,
}: FormProps) {
  const { t } = useTranslation()
  const names = useLedgerNames()
  const allAccounts = names.accounts.data
  const allCategories = names.categories.data

  if (allAccounts === undefined || allCategories === undefined) {
    return (
      <div className="px-6 pb-6">
        {names.isError ? (
          <LoadFailed onRetry={names.refetch}>
            {t('transactions.form.loadFailed')}
          </LoadFailed>
        ) : (
          <Loading>{t('transactions.form.loading')}</Loading>
        )}
      </div>
    )
  }

  // Archived accounts and categories are not offered, except those the transaction being edited
  // already uses: the API lets a correction keep them, but not pick another one.
  const kept = new Set(
    editing === undefined
      ? []
      : [
          editing.accountId,
          editing.fromAccountId,
          editing.toAccountId,
          editing.categoryId,
        ],
  )
  const accounts = allAccounts.filter(
    (account) => !account.archived || kept.has(account.id),
  )
  const categories = allCategories.filter(
    (category) => !category.archived || kept.has(category.id),
  )

  if (accounts.length === 0) {
    return <NoAccounts onClose={onClose} />
  }
  return (
    <TransactionFields
      editing={editing}
      receipt={receipt}
      accounts={accounts}
      categories={categories}
      idempotencyKey={idempotencyKey}
      onSaved={onSaved}
      onClose={onClose}
    />
  )
}

function defaultValues(
  editing: Transaction | undefined,
  receipt: ScannedReceipt | undefined,
  accounts: Account[],
  categories: Category[],
  language: string,
): FormValues {
  const active = accounts.filter((account) => !account.archived)
  const first = active[0]?.id ?? ''
  const blank: FormValues = {
    type: 'EXPENSE',
    amount: '',
    description: '',
    expenseCategoryId: '',
    incomeCategoryId: '',
    accountId: first,
    fromAccountId: first,
    toAccountId: active[1]?.id ?? '',
    occurredOn: today(),
  }
  if (receipt !== undefined) {
    // The draft from the receipt: its total and date, and what the person told the app about the
    // shop before. A category archived since is not offered, so it is not picked either.
    const { draft } = receipt
    const type = draft.type === 'INCOME' ? 'INCOME' : 'EXPENSE'
    const category = categories.find(
      (found) => found.id === draft.categoryId && found.kind === type,
    )
    return {
      ...blank,
      type,
      amount: moneyInputText(draft.amount, language),
      description: draft.description,
      [categoryField(type)]: category?.id ?? '',
      occurredOn: draft.occurredOn,
    }
  }
  if (editing === undefined) {
    return blank
  }
  const values: FormValues = {
    ...blank,
    type: editing.type,
    amount: moneyInputText(editing.amount, language),
    description: editing.description,
    occurredOn: editing.occurredOn,
  }
  if (editing.type === 'TRANSFER') {
    values.fromAccountId = editing.fromAccountId ?? ''
    values.toAccountId = editing.toAccountId ?? ''
    // Should the edit turn it into an expense, it was paid from where the money left.
    values.accountId = editing.fromAccountId ?? first
  } else {
    values[categoryField(editing.type)] = editing.categoryId ?? ''
    values.accountId = editing.accountId ?? ''
    values.fromAccountId = editing.accountId ?? first
  }
  return values
}

/**
 * What `POST /v1/invoices` records from the form: the receipt's code again, the account, category
 * and description chosen, and the amount and the day only where the person changed the receipt's
 * (a receipt paid partly in cash, say). The receipt keeps what its code said.
 */
function asNewReceipt(
  transaction: NewTransaction,
  { qrCode, draft }: ScannedReceipt,
): NewReceipt {
  return {
    qrCode,
    accountId: transaction.accountId ?? '',
    categoryId: transaction.categoryId ?? '',
    description: transaction.description,
    ...(transaction.amount.amountMinor !== draft.amount.amountMinor && {
      amount: transaction.amount,
    }),
    ...(transaction.occurredOn !== draft.occurredOn && {
      occurredOn: transaction.occurredOn,
    }),
  }
}

/** The ids of the elements that describe a field, those that are shown. */
function describedBy(...ids: (string | false | undefined)[]) {
  return ids.filter(Boolean).join(' ') || undefined
}

function TransactionFields({
  editing,
  receipt,
  accounts,
  categories,
  idempotencyKey,
  onSaved,
  onClose,
}: {
  editing: Transaction | undefined
  receipt: ReceiptForForm | undefined
  accounts: Account[]
  categories: Category[]
  /** One for as long as the dialog is open (DialogSteps). */
  idempotencyKey: string
  onSaved: (saved: Transaction) => void
  onClose: () => void
}) {
  const { t, i18n: translator } = useTranslation()
  const language = translator.resolvedLanguage ?? 'en'
  const queryClient = useQueryClient()
  const create = useCreateTransaction(idempotencyKey)
  const reverse = useReverseTransaction(idempotencyKey)
  const createReceipt = useCreateReceipt(idempotencyKey)
  const ids = {
    amount: useId(),
    amountHint: useId(),
    amountError: useId(),
    currency: useId(),
    description: useId(),
    descriptionHint: useId(),
    descriptionError: useId(),
    categoryError: useId(),
    account: useId(),
    accountError: useId(),
    from: useId(),
    fromError: useId(),
    to: useId(),
    toError: useId(),
    date: useId(),
    dateHint: useId(),
    dateError: useId(),
  }

  const form = useForm<FormValues, unknown, NewTransaction>({
    resolver: zodResolver(transactionSchema),
    defaultValues: defaultValues(
      editing,
      receipt?.scanned,
      accounts,
      categories,
      language,
    ),
  })
  const type = useWatch({ control: form.control, name: 'type' })
  const [newCategoryButton, setNewCategoryButton] =
    useState<HTMLElement | null>(null)
  const [addingCategory, setAddingCategory] = useState(false)
  const createCategory = useCreateCategory()
  const draft = receipt?.scanned.draft
  const shopName = draft === undefined ? undefined : rememberedName(draft)

  const submit = form.handleSubmit(async (transaction) => {
    try {
      if (receipt !== undefined) {
        const saved = await createReceipt.mutateAsync(
          asNewReceipt(transaction, receipt.scanned),
        )
        receipt.onSaved(saved, transaction.occurredOn)
      } else if (editing === undefined) {
        onSaved(await create.mutateAsync(transaction))
      } else if (sameTransaction(transaction, asNewTransaction(editing))) {
        onSaved(editing)
      } else {
        const detail = await reverse.mutateAsync({
          id: editing.id,
          replacement: transaction,
        })
        onSaved(detail.transaction)
      }
    } catch (error) {
      if (error instanceof ApiError) {
        if (
          receipt !== undefined &&
          error.code === 'receipt_already_recorded'
        ) {
          const again = await draftRecordedSince(receipt.scanned.qrCode)
          if (again !== undefined) {
            receipt.onChange(again)
            return
          }
        }
        if (error.code === 'category_archived') {
          form.setError(
            categoryField(transaction.type),
            { message: t('errors.categoryArchived') },
            { shouldFocus: true },
          )
          return
        }
        if (
          error.code === 'idempotency_key_reused' ||
          error.code === 'transaction_already_reversed'
        ) {
          // Saved by an earlier attempt, or changed elsewhere: the lists are behind.
          void queryClient.invalidateQueries({ queryKey: transactionsKey })
          void queryClient.invalidateQueries({ queryKey: accountsKey })
        }
      }
      form.setError('root.server', { message: apiErrorMessage(error, t) })
    }
  })

  const kind = categoryKind(type)
  const kindCategories = categories.filter((category) => category.kind === kind)
  const { symbol, symbolFirst, zero } = currencyLayout(CURRENCY, language)
  const sign = type === 'EXPENSE' ? '−' : type === 'INCOME' ? '+' : ''
  const accountOption = (account: Account) => {
    const name = account.archived
      ? t('transactions.form.archivedOption', { name: account.name })
      : account.name
    return t('transactions.form.accountOption', {
      name,
      balance: formatMoney(account.balance, language),
    })
  }
  const accountOptions = (value: string) => (
    <>
      {value === '' && (
        <NativeSelectOption value="" disabled>
          {t('transactions.form.pickAccount')}
        </NativeSelectOption>
      )}
      {accounts.map((account) => (
        <NativeSelectOption key={account.id} value={account.id}>
          {accountOption(account)}
        </NativeSelectOption>
      ))}
    </>
  )

  return (
    <>
      <form
        onSubmit={submit}
        noValidate
        className="flex min-h-0 flex-1 flex-col"
      >
        <div className="flex min-h-0 flex-1 flex-col gap-4.5 overflow-y-auto px-6 pt-3 pb-5">
          {receipt === undefined ? (
            <FieldSet className="gap-0">
              <FieldLegend className="sr-only">
                {t('transactions.form.type')}
              </FieldLegend>
              <div className="grid grid-cols-3 gap-0.5 rounded-[10px] bg-muted p-[3px]">
                {transactionTypes.map((option) => (
                  <label
                    key={option}
                    className="flex h-8.5 cursor-pointer items-center justify-center rounded-lg font-medium text-muted-foreground transition-colors has-checked:bg-background has-checked:text-foreground has-checked:shadow-xs has-focus-visible:ring-3 has-focus-visible:ring-ring/50"
                  >
                    <input
                      type="radio"
                      value={option}
                      className="sr-only"
                      {...form.register('type')}
                    />
                    {t(`transactions.types.${option}`)}
                  </label>
                ))}
              </div>
            </FieldSet>
          ) : (
            // A receipt says what it is: an invoice is an expense, a credit note an income.
            <>
              <ReceiptSummary
                receipt={receipt.scanned}
                onScanAgain={receipt.onScanAgain}
              />
              {receipt.scanned.draft.recorded !== undefined && (
                <AlreadyRecorded
                  recording={receipt.scanned.draft.recorded}
                  onOpen={onClose}
                />
              )}
            </>
          )}

          <Controller
            name="amount"
            control={form.control}
            render={({ field, fieldState }) => (
              <Field data-invalid={fieldState.invalid} className="gap-1.5">
                <LabelRow
                  hint={receipt !== undefined && t('receipts.form.fromReceipt')}
                  hintId={ids.amountHint}
                >
                  <FieldLabel htmlFor={ids.amount}>
                    {t('transactions.form.amount')}
                  </FieldLabel>
                </LabelRow>
                <InputGroup
                  className={cn(
                    'h-14 rounded-xl',
                    type === 'INCOME' && 'text-income-text',
                  )}
                >
                  <InputGroupInput
                    {...field}
                    id={ids.amount}
                    type="text"
                    // The decimal keypad on phones, with the comma or the point of their region.
                    inputMode="decimal"
                    autoComplete="off"
                    spellCheck={false}
                    placeholder={zero}
                    aria-invalid={fieldState.invalid}
                    aria-describedby={describedBy(
                      ids.currency,
                      receipt !== undefined && ids.amountHint,
                      fieldState.invalid && ids.amountError,
                    )}
                    className="h-full text-[28px] font-semibold tracking-tight text-inherit tabular-nums md:text-[28px]"
                  />
                  {(sign !== '' || symbolFirst) && (
                    // The sign repeats the type chosen above; screen readers have that already.
                    <InputGroupAddon
                      align="inline-start"
                      aria-hidden
                      className="pl-3.5 text-[28px] font-semibold tracking-tight text-inherit"
                    >
                      {sign}
                      {symbolFirst && symbol}
                    </InputGroupAddon>
                  )}
                  {!symbolFirst && (
                    <InputGroupAddon
                      align="inline-end"
                      aria-hidden
                      className="text-[28px] font-semibold text-inherit"
                    >
                      {symbol}
                    </InputGroupAddon>
                  )}
                  <InputGroupAddon align="inline-end" className="pr-3.5">
                    <span
                      id={ids.currency}
                      className="rounded-md bg-muted px-2 py-0.5 text-xs font-semibold text-foreground/70"
                    >
                      {CURRENCY}
                    </span>
                  </InputGroupAddon>
                </InputGroup>
                <FieldError id={ids.amountError} errors={[fieldState.error]} />
              </Field>
            )}
          />

          <Controller
            name="description"
            control={form.control}
            render={({ field, fieldState }) => (
              <Field data-invalid={fieldState.invalid} className="gap-1.5">
                <FieldLabel htmlFor={ids.description}>
                  {t('transactions.form.description')}
                </FieldLabel>
                <Input
                  {...field}
                  id={ids.description}
                  autoComplete="off"
                  placeholder={t(
                    `transactions.form.descriptionPlaceholder.${type}`,
                  )}
                  aria-invalid={fieldState.invalid}
                  aria-describedby={describedBy(
                    draft !== undefined && ids.descriptionHint,
                    fieldState.invalid && ids.descriptionError,
                  )}
                  className="h-10"
                />
                {draft !== undefined && (
                  // Saving remembers the description as this shop's name, for its next receipt.
                  <p
                    id={ids.descriptionHint}
                    className="text-[13px] text-muted-foreground"
                  >
                    {shopName === undefined
                      ? t('receipts.form.descriptionNew')
                      : t('receipts.form.descriptionRemembered', {
                          taxId: formatTaxId(draft.merchantTaxId),
                        })}
                  </p>
                )}
                <FieldError
                  id={ids.descriptionError}
                  errors={[fieldState.error]}
                />
              </Field>
            )}
          />

          {type !== 'TRANSFER' && (
            <CategoryChips
              key={kind}
              kind={kind}
              categories={kindCategories}
              name={categoryField(type)}
              register={form.register}
              error={form.formState.errors[categoryField(type)]?.message}
              errorId={ids.categoryError}
              // An invoice's category is remembered for its shop; a credit note's is not
              // (docs/architecture.md, Receipts).
              hint={
                draft?.type === 'EXPENSE'
                  ? draft.categoryId === undefined
                    ? t('receipts.form.categoryWithName')
                    : t('receipts.form.categoryRemembered')
                  : undefined
              }
              onNewCategory={(button) => {
                setNewCategoryButton(button)
                setAddingCategory(true)
              }}
            />
          )}

          {type === 'TRANSFER' ? (
            <div className="grid grid-cols-[minmax(0,1fr)_1.5rem_minmax(0,1fr)] items-start gap-2">
              <Controller
                name="fromAccountId"
                control={form.control}
                render={({ field, fieldState }) => (
                  <Field data-invalid={fieldState.invalid} className="gap-1.5">
                    <FieldLabel htmlFor={ids.from}>
                      {t('transactions.form.from')}
                    </FieldLabel>
                    <NativeSelect
                      {...field}
                      id={ids.from}
                      className="h-10 w-full"
                      aria-invalid={fieldState.invalid}
                      aria-describedby={
                        fieldState.invalid ? ids.fromError : undefined
                      }
                    >
                      {accountOptions(field.value)}
                    </NativeSelect>
                    <FieldError
                      id={ids.fromError}
                      errors={[fieldState.error]}
                    />
                  </Field>
                )}
              />
              <ArrowRight
                aria-hidden
                className="mt-[2.15rem] size-4 justify-self-center text-muted-foreground"
              />
              <Controller
                name="toAccountId"
                control={form.control}
                render={({ field, fieldState }) => (
                  <Field data-invalid={fieldState.invalid} className="gap-1.5">
                    <FieldLabel htmlFor={ids.to}>
                      {t('transactions.form.to')}
                    </FieldLabel>
                    <NativeSelect
                      {...field}
                      id={ids.to}
                      className="h-10 w-full"
                      aria-invalid={fieldState.invalid}
                      aria-describedby={
                        fieldState.invalid ? ids.toError : undefined
                      }
                    >
                      {accountOptions(field.value)}
                    </NativeSelect>
                    <FieldError id={ids.toError} errors={[fieldState.error]} />
                  </Field>
                )}
              />
            </div>
          ) : (
            <Controller
              name="accountId"
              control={form.control}
              render={({ field, fieldState }) => (
                <Field data-invalid={fieldState.invalid} className="gap-1.5">
                  <FieldLabel htmlFor={ids.account}>
                    {type === 'INCOME'
                      ? t('transactions.form.receivedIn')
                      : t('transactions.form.paidFrom')}
                  </FieldLabel>
                  <NativeSelect
                    {...field}
                    id={ids.account}
                    className="h-10 w-full"
                    aria-invalid={fieldState.invalid}
                    aria-describedby={
                      fieldState.invalid ? ids.accountError : undefined
                    }
                  >
                    {accountOptions(field.value)}
                  </NativeSelect>
                  <FieldError
                    id={ids.accountError}
                    errors={[fieldState.error]}
                  />
                </Field>
              )}
            />
          )}

          <Controller
            name="occurredOn"
            control={form.control}
            render={({ field, fieldState }) => (
              <Field data-invalid={fieldState.invalid} className="gap-1.5">
                <LabelRow
                  hint={receipt !== undefined && t('receipts.form.fromReceipt')}
                  hintId={ids.dateHint}
                >
                  <FieldLabel htmlFor={ids.date}>
                    {t('transactions.form.date')}
                  </FieldLabel>
                </LabelRow>
                <Input
                  {...field}
                  id={ids.date}
                  type="date"
                  aria-invalid={fieldState.invalid}
                  aria-describedby={describedBy(
                    receipt !== undefined && ids.dateHint,
                    fieldState.invalid && ids.dateError,
                  )}
                  className="h-10"
                />
                <FieldError id={ids.dateError} errors={[fieldState.error]} />
              </Field>
            )}
          />

          {type === 'TRANSFER' && (
            <Note>{t('transactions.form.transferNote')}</Note>
          )}
          {editing !== undefined && (
            <Note>{t('transactions.form.editNote')}</Note>
          )}

          <FormError form={form} />
        </div>

        <div className="flex flex-wrap items-center justify-between gap-3 border-t px-6 py-4">
          <span className="inline-flex items-center gap-1.5 text-xs text-muted-foreground">
            <ShieldCheck aria-hidden className="size-3.5" />
            {t('transactions.form.savedOnce')}
          </span>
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
            <Button
              type="submit"
              size="lg"
              className="h-10 px-4"
              // A receipt recorded already would be refused until its transaction is reversed.
              disabled={
                form.formState.isSubmitting || draft?.recorded !== undefined
              }
            >
              {editing === undefined
                ? t(`transactions.form.submit.${type}`)
                : t('transactions.form.saveChanges')}
            </Button>
          </div>
        </div>
      </form>

      {/* Outside the form above: React sends a portal's events up its component tree, so a
          submit inside this dialog would also submit the transaction. */}
      <NameDialog
        open={addingCategory}
        onOpenChange={setAddingCategory}
        title={t(`categories.new.${kind}`)}
        submitLabel={t('categories.add')}
        initialIcon={defaultIcon}
        onSave={async ({ name, icon }) => {
          const category = await createCategory.mutateAsync({
            kind,
            ...naming(kind, name, t),
            icon,
          })
          form.setValue(categoryField(type), category.id, {
            shouldValidate: form.formState.isSubmitted,
          })
        }}
        nameError={(error) =>
          error instanceof ApiError && error.code === 'category_name_taken'
            ? t(`categories.nameTaken.${kind}`)
            : undefined
        }
        returnFocusTo={newCategoryButton}
      />
    </>
  )
}

/** The categories of one kind as chips, as in the design canvas, and "New category" after them. */
function CategoryChips({
  kind,
  categories,
  name,
  register,
  error,
  errorId,
  hint,
  onNewCategory,
}: {
  kind: CategoryKind
  categories: Category[]
  name: 'expenseCategoryId' | 'incomeCategoryId'
  /** Called here, after the amount and the description: a failed check focuses the first field. */
  register: UseFormRegister<FormValues>
  error: string | undefined
  errorId: string
  /** Where the choice came from, such as a receipt's shop: "Remembered". */
  hint?: string
  /** Gets the chip, for the dialog to give the focus back to. */
  onNewCategory: (button: HTMLElement) => void
}) {
  const { t } = useTranslation()
  return (
    <FieldSet
      className="gap-0"
      data-invalid={error !== undefined}
      aria-describedby={error === undefined ? undefined : errorId}
    >
      <FieldLegend
        variant="label"
        className="mb-2 flex w-full items-baseline justify-between gap-3"
      >
        {t('transactions.form.category')}
        {hint !== undefined && (
          <span className="text-[13px] font-normal text-muted-foreground">
            {hint}
          </span>
        )}
      </FieldLegend>
      <div className="flex flex-wrap gap-2">
        {categories
          .filter((category) => category.kind === kind)
          .map((category) => {
            const Icon = categoryIcon(category)
            return (
              <label
                key={category.id}
                className="inline-flex h-9 cursor-pointer items-center gap-1.5 rounded-full border bg-background px-3 font-medium transition-colors hover:bg-muted/60 has-checked:border-primary has-checked:bg-primary has-checked:text-primary-foreground has-focus-visible:ring-3 has-focus-visible:ring-ring/50"
              >
                <input
                  type="radio"
                  value={category.id}
                  className="sr-only"
                  aria-invalid={error !== undefined}
                  {...register(name)}
                />
                <Icon aria-hidden className="size-3.75" />
                {category.archived
                  ? t('transactions.form.archivedOption', {
                      name: categoryName(category, t),
                    })
                  : categoryName(category, t)}
              </label>
            )
          })}
        <button
          type="button"
          onClick={(event) => onNewCategory(event.currentTarget)}
          className="inline-flex h-9 items-center gap-1.5 rounded-full border border-dashed border-foreground/20 bg-background px-3 font-medium text-foreground/70 transition-colors outline-none hover:bg-muted/60 focus-visible:ring-3 focus-visible:ring-ring/50"
        >
          <Plus aria-hidden className="size-3.75" />
          {t('transactions.form.newCategory')}
        </button>
      </div>
      {error !== undefined && (
        <p id={errorId} role="alert" className="mt-2 text-sm text-destructive">
          {error}
        </p>
      )}
    </FieldSet>
  )
}

/** A field's label with, at its right, where its value came from: "From the receipt". */
function LabelRow({
  hint,
  hintId,
  children,
}: {
  hint: string | false
  hintId: string
  children: ReactNode
}) {
  if (hint === false) {
    return children
  }
  return (
    <div className="flex items-baseline justify-between gap-3">
      {children}
      <span id={hintId} className="text-[13px] text-muted-foreground">
        {hint}
      </span>
    </div>
  )
}

function Note({ children }: { children: string }) {
  return (
    <p className="flex items-start gap-2 rounded-[10px] bg-muted px-3 py-2.5 text-[13px] text-foreground/70">
      <Info aria-hidden className="mt-0.5 size-4 flex-none" />
      {children}
    </p>
  )
}

/** Money moves from or to an account, so there must be one before a transaction. */
function NoAccounts({ onClose }: { onClose: () => void }) {
  const { t } = useTranslation()
  return (
    <div className="flex flex-col items-center gap-3 px-6 pt-4 pb-8 text-center">
      <span className="grid size-10 place-items-center rounded-[10px] bg-muted text-foreground/80">
        <Landmark aria-hidden className="size-5" />
      </span>
      <p className="font-semibold">{t('transactions.form.noAccounts.title')}</p>
      <p className="max-w-sm text-muted-foreground">
        {t('transactions.form.noAccounts.description')}
      </p>
      <Button asChild size="lg">
        <Link to="/accounts" onClick={onClose}>
          {t('transactions.form.noAccounts.action')}
        </Link>
      </Button>
    </div>
  )
}
