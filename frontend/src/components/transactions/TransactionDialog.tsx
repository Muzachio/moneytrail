import { zodResolver } from '@hookform/resolvers/zod'
import { useQueryClient } from '@tanstack/react-query'
import {
  ArrowRight,
  ChevronDown,
  Info,
  Landmark,
  Plus,
  ScanLine,
  ShieldCheck,
} from 'lucide-react'
import { type ChangeEvent, type ReactNode, useId, useState } from 'react'
import {
  Controller,
  useForm,
  type UseFormRegister,
  type UseFormReturn,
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
  type NewRecurringRule,
  type RecurringFrequency,
  type RecurringRule,
  type RecurringRuleUpdate,
  recurringRulesKey,
  useCreateRecurringRule,
  useUpdateRecurringRule,
} from '@/api/recurring'
import {
  type NewTransaction,
  type Transaction,
  type TransactionType,
  transactionsKey,
  useCategoryUse,
  useCreateTransaction,
  useReverseTransaction,
} from '@/api/transactions'
import { FormError } from '@/components/FormError'
import { NameDialog } from '@/components/NameDialog'
import { LoadFailed, Loading } from '@/components/QueryState'
import { RepeatFields } from '@/components/recurring/RepeatFields'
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
  mostUsedCategories,
  naming,
} from '@/lib/categories'
import {
  apiToday,
  type Day,
  formatDay,
  isDay,
  monthOf,
  today,
} from '@/lib/dates'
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
import { earliestStart, frequencies, ruleLocation } from '@/lib/recurring'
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
  /**
   * A recurring rule to edit instead of a transaction: what its next transactions record and its
   * end. Saving it goes to the rule in the Recurring tab, as saving a new one does.
   */
  editingRule?: RecurringRule
  /** How often a new transaction repeats at first, as from the Recurring tab; never by default. */
  repeat?: RecurringFrequency
}

/**
 * The new-transaction dialog of the design canvas, for an expense, an income or a transfer, typed
 * or from a scanned receipt, and repeated by a recurring rule if the person chooses. Opened with a
 * transaction to edit, it starts filled in and saves the edit as a reversal of the transaction plus
 * its correction, in one request; opened with a rule, it changes the rule.
 */
export function TransactionDialog({
  open,
  onOpenChange,
  editing,
  onSaved,
  returnFocusTo,
  start,
  editingRule,
  repeat,
}: TransactionDialogProps) {
  // Asked for while the dialog is still closed, for the form to have it when it opens.
  useCategoryUse(monthOf(today()))
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent
        aria-describedby={undefined}
        // The close button in line with the header's: the same middle, and its cross where the
        // fields end.
        className="flex max-h-[calc(100svh-2rem)] flex-col gap-0 p-0 *:data-[slot=dialog-close]:top-5.5 *:data-[slot=dialog-close]:right-4.5 sm:max-w-130"
        onCloseAutoFocus={(event) => returnFocus(event, returnFocusTo)}
      >
        {/* Inside the content, so each opening starts again: its first step, a new form and a new
            Idempotency-Key. */}
        <DialogSteps
          editing={editing}
          editingRule={editingRule}
          repeat={repeat}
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
  editingRule,
  repeat,
  start,
  onSaved,
  onClose,
}: {
  editing: Transaction | undefined
  editingRule: RecurringRule | undefined
  repeat: RecurringFrequency | undefined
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
  // The type picked in the form, which starts as an expense each time it shows.
  const [type, setType] = useState<TransactionType>('EXPENSE')

  const title =
    step.name === 'scan'
      ? t('receipts.scan')
      : step.name === 'receipt'
        ? step.receipt.draft.type === 'INCOME'
          ? t('receipts.form.title.INCOME')
          : t('receipts.form.title.EXPENSE')
        : editingRule !== undefined
          ? t('recurring.form.editTitle')
          : editing === undefined
            ? t('transactions.form.newTitle')
            : t('transactions.form.editTitle')

  return (
    <>
      <DialogHeader className="min-h-14 flex-row items-center gap-2 px-6 pt-5 pr-14 pb-1">
        <DialogTitle className="text-lg font-semibold">{title}</DialogTitle>
        {/* A receipt is one purchase, never repeated: not offered for a recurring transaction. Nor
            for an income: a credit note says itself that it is one, wherever it is scanned from. */}
        {step.name === 'form' &&
          type === 'EXPENSE' &&
          editing === undefined &&
          editingRule === undefined &&
          repeat === undefined && (
            <Button
              variant="outline"
              className="ml-auto"
              onClick={() => setStep({ name: 'scan' })}
            >
              <ScanLine aria-hidden />
              {/* Narrow phones have room for the icon only, next to the longest title. */}
              <span className="max-[389px]:sr-only">
                {t('receipts.scanShort')}
              </span>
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
          rule={editingRule}
          repeat={repeat}
          idempotencyKey={idempotencyKey}
          onTypeChange={setType}
          onSaved={onSaved}
          onRuleSaved={(rule) => {
            onClose()
            void navigate(ruleLocation(rule.id))
          }}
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
  // A new transaction's Repeat section; a rule being edited keeps its frequency and only ends.
  repeat: z.enum(['NEVER', ...frequencies]),
  ends: z.enum(['never', 'date']),
  endsOn: z.string(),
})

export type FormValues = z.input<typeof formSchema>
type FormField = keyof FormValues

/** How the transaction repeats, when it does: a rule from its date on, until `endsOn` if given. */
type Repeat = { frequency: RecurringFrequency; endsOn?: Day }

/** What the form saves: a transaction, repeated by a rule when `repeat` says how. */
type Saving = { transaction: NewTransaction; repeat?: Repeat }

/** The dialog's form, for the sections drawn apart from it, such as Repeat. */
export type TransactionFormApi = UseFormReturn<FormValues, unknown, Saving>

function categoryField(type: TransactionType) {
  return type === 'INCOME' ? 'incomeCategoryId' : 'expenseCategoryId'
}

function categoryKind(type: TransactionType): CategoryKind {
  return type === 'INCOME' ? 'INCOME' : 'EXPENSE'
}

function dayInMessage(day: Day) {
  return formatDay(day, i18n.resolvedLanguage ?? 'en', {
    day: 'numeric',
    month: 'long',
    year: 'numeric',
  })
}

/**
 * What the form holds, checked as a whole so that every problem shows at once, and turned into the
 * body of `POST /v1/transactions`, with how it repeats when it does. Messages are looked up as the
 * form is checked, so they come out in the language the person is using then. The days a rule may
 * take are the API's (`invalid_period`), counted from today on its calendar.
 *
 * @param rule the rule being edited, which keeps its frequency and its first day
 */
const savingSchema = (rule: RecurringRule | undefined) =>
  formSchema.transform((values, context): Saving => {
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

    const frequency =
      rule?.frequency ?? (values.repeat === 'NEVER' ? undefined : values.repeat)
    const startsOn = rule?.startsOn ?? values.occurredOn
    if (frequency !== undefined) {
      const apiDay = apiToday()
      const earliest = earliestStart(apiDay)
      if (rule === undefined && isDay(startsOn) && startsOn < earliest) {
        problem(
          'occurredOn',
          i18n.t('recurring.form.startsTooEarly', {
            date: dayInMessage(earliest),
          }),
        )
      }
      if (values.ends === 'date') {
        if (!isDay(values.endsOn)) {
          problem('endsOn', i18n.t('recurring.form.lastDateRequired'))
        } else if (isDay(startsOn) && values.endsOn < startsOn) {
          problem(
            'endsOn',
            i18n.t('recurring.form.lastDateBeforeStart', {
              date: dayInMessage(startsOn),
            }),
          )
        } else if (
          // A change applies to the transactions still to come: the past keeps its end.
          rule !== undefined &&
          values.endsOn !== rule.endsOn &&
          values.endsOn < apiDay
        ) {
          problem('endsOn', i18n.t('recurring.form.lastDateBeforeToday'))
        }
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
    const transaction: NewTransaction =
      values.type === 'TRANSFER'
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
    if (frequency === undefined) {
      return { transaction }
    }
    return {
      transaction,
      repeat: {
        frequency,
        ...(values.ends === 'date' && { endsOn: values.endsOn }),
      },
    }
  })

/** The body of `POST /v1/recurring-rules` for `transaction`: it repeats from its date on. */
function asNewRule(
  { occurredOn, ...transaction }: NewTransaction,
  { frequency, endsOn }: Repeat,
): NewRecurringRule {
  return {
    ...transaction,
    frequency,
    startsOn: occurredOn,
    ...(endsOn !== undefined && { endsOn }),
  }
}

/**
 * What `PATCH /v1/recurring-rules/{id}` changes: only what the person changed, so that an account
 * archived since, which a paused rule may keep, is not sent back to be refused. `resume` resumes a
 * rule the app paused, once the person chose what to change. Nothing when nothing changed.
 */
function ruleUpdate(
  rule: RecurringRule,
  transaction: NewTransaction,
  repeat: Repeat | undefined,
  resume: boolean,
): RecurringRuleUpdate | undefined {
  const update: RecurringRuleUpdate = {}
  if (
    transaction.amount.amountMinor !== rule.amount.amountMinor ||
    transaction.amount.currency !== rule.amount.currency
  ) {
    update.amount = transaction.amount
  }
  if (transaction.description !== rule.description) {
    update.description = transaction.description
  }
  const ids = [
    'categoryId',
    'accountId',
    'fromAccountId',
    'toAccountId',
  ] as const
  for (const id of ids) {
    if (transaction[id] !== undefined && transaction[id] !== rule[id]) {
      update[id] = transaction[id]
    }
  }
  const endsOn = repeat?.endsOn
  if (endsOn !== rule.endsOn) {
    if (endsOn === undefined) {
      update.noEnd = true
    } else {
      update.endsOn = endsOn
    }
  }
  if (resume) {
    update.paused = false
  }
  return Object.keys(update).length === 0 ? undefined : update
}

type FormProps = {
  editing: Transaction | undefined
  receipt: ReceiptForForm | undefined
  /** The rule being edited instead of a transaction. */
  rule: RecurringRule | undefined
  /** How often a new transaction repeats at first. */
  repeat: RecurringFrequency | undefined
  idempotencyKey: string
  /** Gets the type picked, for the header to offer the scan only for an expense. */
  onTypeChange: (type: TransactionType) => void
  onSaved: (saved: Transaction) => void
  /** Gets the rule saved, new or changed. */
  onRuleSaved: (saved: RecurringRule) => void
  onClose: () => void
}

function TransactionForm({
  editing,
  receipt,
  rule,
  repeat,
  idempotencyKey,
  onTypeChange,
  onSaved,
  onRuleSaved,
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

  // Archived accounts and categories are not offered, except those the transaction or the rule
  // being edited already uses: the API lets a correction, or a paused rule, keep them, but not pick
  // another one.
  const using = editing ?? rule
  const kept = new Set(
    using === undefined
      ? []
      : [
          using.accountId,
          using.fromAccountId,
          using.toAccountId,
          using.categoryId,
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
      rule={rule}
      repeat={repeat}
      accounts={accounts}
      categories={categories}
      idempotencyKey={idempotencyKey}
      onTypeChange={onTypeChange}
      onSaved={onSaved}
      onRuleSaved={onRuleSaved}
      onClose={onClose}
    />
  )
}

function defaultValues(
  {
    editing,
    receipt,
    rule,
    repeat,
  }: {
    editing: Transaction | undefined
    receipt: ScannedReceipt | undefined
    rule: RecurringRule | undefined
    repeat: RecurringFrequency | undefined
  },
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
    // A receipt is one purchase: it is not repeated.
    repeat: receipt === undefined ? (repeat ?? 'NEVER') : 'NEVER',
    ends: 'never',
    endsOn: '',
  }
  if (rule !== undefined) {
    return withAccounts(
      {
        ...blank,
        type: rule.type,
        amount: moneyInputText(rule.amount, language),
        description: rule.description,
        // Not shown: a rule's first day never changes.
        occurredOn: rule.startsOn,
        repeat: rule.frequency,
        ends: rule.endsOn === undefined ? 'never' : 'date',
        endsOn: rule.endsOn ?? '',
      },
      rule,
      first,
    )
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
  return withAccounts(
    {
      ...blank,
      type: editing.type,
      amount: moneyInputText(editing.amount, language),
      description: editing.description,
      occurredOn: editing.occurredOn,
    },
    editing,
    first,
  )
}

/** `values` with the category and the accounts of `source`, the transaction or rule being edited. */
function withAccounts(
  values: FormValues,
  source: Transaction | RecurringRule,
  first: string,
): FormValues {
  const filled = { ...values }
  if (source.type === 'TRANSFER') {
    filled.fromAccountId = source.fromAccountId ?? ''
    filled.toAccountId = source.toAccountId ?? ''
    // Should the edit turn it into an expense, it was paid from where the money left.
    filled.accountId = source.fromAccountId ?? first
  } else {
    filled[categoryField(source.type)] = source.categoryId ?? ''
    filled.accountId = source.accountId ?? ''
    filled.fromAccountId = source.accountId ?? first
  }
  return filled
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
  rule,
  repeat,
  accounts,
  categories,
  idempotencyKey,
  onTypeChange,
  onSaved,
  onRuleSaved,
  onClose,
}: {
  editing: Transaction | undefined
  receipt: ReceiptForForm | undefined
  rule: RecurringRule | undefined
  repeat: RecurringFrequency | undefined
  accounts: Account[]
  categories: Category[]
  /** One for as long as the dialog is open (DialogSteps). */
  idempotencyKey: string
  onTypeChange: (type: TransactionType) => void
  onSaved: (saved: Transaction) => void
  onRuleSaved: (saved: RecurringRule) => void
  onClose: () => void
}) {
  const { t, i18n: translator } = useTranslation()
  const language = translator.resolvedLanguage ?? 'en'
  const queryClient = useQueryClient()
  const create = useCreateTransaction(idempotencyKey)
  const reverse = useReverseTransaction(idempotencyKey)
  const createReceipt = useCreateReceipt(idempotencyKey)
  const createRule = useCreateRecurringRule(idempotencyKey)
  const updateRule = useUpdateRecurringRule(idempotencyKey)
  // A rule the app paused, when an account or a category it used was archived say, records again
  // once the person changed what it was refused for: saving the change resumes it.
  const resumes = rule?.status === 'PAUSED' && rule.pausedBecause !== undefined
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

  const form = useForm<FormValues, unknown, Saving>({
    resolver: zodResolver(savingSchema(rule)),
    defaultValues: defaultValues(
      { editing, receipt: receipt?.scanned, rule, repeat },
      accounts,
      categories,
      language,
    ),
  })
  const type = useWatch({ control: form.control, name: 'type' })
  const repeating =
    useWatch({ control: form.control, name: 'repeat' }) !== 'NEVER'
  const categoryId = useWatch({
    control: form.control,
    name: categoryField(type),
  })
  // What the form opened with, if anything: counts that arrive later would move the chips from under
  // a finger.
  const categoryUse = useCategoryUse(monthOf(today()))
  const [use] = useState(categoryUse.data ?? {})
  const [newCategoryButton, setNewCategoryButton] =
    useState<HTMLElement | null>(null)
  const [addingCategory, setAddingCategory] = useState(false)
  const createCategory = useCreateCategory()
  const draft = receipt?.scanned.draft
  const shopName = draft === undefined ? undefined : rememberedName(draft)

  /** The field of the account `transaction` takes that is archived, if one is. */
  const archivedAccountField = (transaction: NewTransaction) => {
    const archived = (id: string | undefined) =>
      accounts.some((account) => account.id === id && account.archived)
    if (transaction.type !== 'TRANSFER') {
      return archived(transaction.accountId) ? 'accountId' : undefined
    }
    return archived(transaction.fromAccountId)
      ? 'fromAccountId'
      : archived(transaction.toAccountId)
        ? 'toAccountId'
        : undefined
  }

  const submit = form.handleSubmit(async ({ transaction, repeat }) => {
    try {
      if (rule !== undefined) {
        const update = ruleUpdate(rule, transaction, repeat, resumes)
        onRuleSaved(
          update === undefined
            ? rule
            : await updateRule.mutateAsync({ id: rule.id, update }),
        )
      } else if (repeat !== undefined) {
        onRuleSaved(
          await createRule.mutateAsync(asNewRule(transaction, repeat)),
        )
      } else if (receipt !== undefined) {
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
        // An archived account is offered only to what already used it: a correction may keep it,
        // but a rule that records again, resumed say, may not.
        const archivedField =
          error.code === 'account_archived'
            ? archivedAccountField(transaction)
            : undefined
        if (archivedField !== undefined) {
          form.setError(
            archivedField,
            { message: t('errors.accountArchived') },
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
          void queryClient.invalidateQueries({ queryKey: recurringRulesKey })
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
          {rule !== undefined ? null : receipt === undefined ? (
            // A rule keeps its type: it is not offered when one is edited.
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
                      {...form.register('type', {
                        // Shared by the three radios: which one it was comes from the event.
                        onChange: (event: ChangeEvent<HTMLInputElement>) =>
                          onTypeChange(event.target.value as TransactionType),
                      })}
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
              categories={kindCategories}
              use={use}
              chosen={categoryId}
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

          {/* A rule's first day, which sets the others, never changes. */}
          {rule === undefined && (
            <Controller
              name="occurredOn"
              control={form.control}
              render={({ field, fieldState }) => (
                <Field data-invalid={fieldState.invalid} className="gap-1.5">
                  <LabelRow
                    hint={
                      receipt !== undefined && t('receipts.form.fromReceipt')
                    }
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
          )}

          {receipt === undefined && editing === undefined && (
            <RepeatFields
              control={form.control}
              register={form.register}
              rule={rule}
            />
          )}

          {type === 'TRANSFER' && (
            <Note>{t('transactions.form.transferNote')}</Note>
          )}
          {editing !== undefined && (
            <Note>{t('transactions.form.editNote')}</Note>
          )}
          {rule !== undefined && (
            <Note>
              {resumes
                ? `${t('recurring.form.editNote')} ${t('recurring.form.resumeNote')}`
                : t('recurring.form.editNote')}
            </Note>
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
              {rule !== undefined
                ? resumes
                  ? t('recurring.form.saveAndResume')
                  : t('transactions.form.saveChanges')
                : editing !== undefined
                  ? t('transactions.form.saveChanges')
                  : repeating && receipt === undefined
                    ? t('recurring.form.submit')
                    : t(`transactions.form.submit.${type}`)}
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

/**
 * The categories of one kind as chips, as in the design canvas: the most used ones, the rest behind
 * "Show all", and "New category" after them. The chosen one always shows, wherever it comes from: a
 * receipt's shop, the transaction being edited or "New category".
 */
function CategoryChips({
  categories,
  use,
  chosen,
  name,
  register,
  error,
  errorId,
  hint,
  onNewCategory,
}: {
  categories: Category[]
  /** How many recent transactions each category has, by id. */
  use: Record<string, number>
  /** The field's value: the id of the category picked, or empty. */
  chosen: string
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
  const listId = useId()
  const [allShown, setAllShown] = useState(false)
  const mostUsed = mostUsedCategories(categories, use)
  const shown = allShown
    ? categories
    : categories.filter(
        (category) => mostUsed.includes(category) || category.id === chosen,
      )
  const action =
    'inline-flex h-9 items-center gap-1.5 rounded-full border border-dashed border-foreground/20 bg-background px-3 font-medium text-foreground/70 transition-colors outline-none hover:bg-muted/60 focus-visible:ring-3 focus-visible:ring-ring/50'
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
      <div id={listId} className="flex flex-wrap gap-2">
        {shown.map((category) => {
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
        {mostUsed.length < categories.length && (
          <button
            type="button"
            aria-expanded={allShown}
            aria-controls={listId}
            onClick={() => setAllShown(!allShown)}
            className={action}
          >
            <ChevronDown
              aria-hidden
              className={cn(
                'size-3.75 transition-transform',
                allShown && 'rotate-180',
              )}
            />
            {allShown
              ? t('transactions.form.showFewer')
              : t('transactions.form.showAll')}
          </button>
        )}
        <button
          type="button"
          onClick={(event) => onNewCategory(event.currentTarget)}
          className={action}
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
