import type { Account, AccountUpdate, NewAccount } from '@/api/accounts'
import type {
  Category,
  CategoryIcon,
  CategoryKey,
  CategoryKind,
  CategoryUpdate,
  NewCategory,
} from '@/api/categories'
import { i18n } from '@/i18n/i18n'
import type { CurrentUser } from '@/api/session'
import type {
  ImportChoice,
  ImportMapping,
  StatementImport,
} from '@/api/imports'
import type { NewReceipt, Receipt } from '@/api/invoices'
import type { NewRecurringRule, RecurringRuleUpdate } from '@/api/recurring'
import type {
  ExportQuery,
  NewTransaction,
  Transaction,
} from '@/api/transactions'
import type { GroupMirrorSettings } from '@/api/groupMirror'
import type { Profile } from '@/api/groups'
import { apiToday, monthOf } from '@/lib/dates'
import type { Money } from '@/lib/money'
import type {
  TestExpense,
  TestGroupCategory,
  TestSettlement,
} from './fakeGroupExpenses'
import type { TestActivity } from './fakeSettlements'
import {
  type FakeAnswer,
  fakeGroups,
  type TestGroup,
  type TestInvite,
} from './fakeGroups'
import { fakeBudgets, type TestBudget } from './fakeBudgets'
import { transactionsCsv } from './fakeExport'
import { fakeImports } from './fakeImports'
import { fakeMirrors } from './fakeMirrors'
import { fakeReceipts, type TestMerchant } from './fakeReceipts'
import { fakeRecurring, type TestRule } from './fakeRecurring'
import { fakeTransactions, Refused } from './fakeTransactions'

/** The invented user of the tests and the demo. */
export const testUser: CurrentUser = {
  id: '0199f0a2-7c3e-7d4b-9c1a-2b3c4d5e6f70',
  email: 'ana.teste@example.com',
  name: 'Ana Teste',
}

export function euros(amountMinor: number) {
  return { amountMinor, currency: 'EUR' }
}

let lastId = 0

/** A UUID-shaped id, different for every call. */
export function testId() {
  lastId += 1
  return `00000000-0000-4000-8000-${String(lastId).padStart(12, '0')}`
}

/** An invented account: an empty checking account unless `overrides` say otherwise. */
export function testAccount(
  overrides: Partial<Account> & Pick<Account, 'name'>,
): Account {
  return {
    id: testId(),
    type: 'CHECKING',
    currency: 'EUR',
    balance: euros(0),
    changeThisMonth: euros(0),
    archived: false,
    ...overrides,
  }
}

/**
 * The default categories every user starts with, in the API's order, none renamed: each called by
 * its known name, with its own icon.
 */
export function defaultCategories(): Category[] {
  const expense: [CategoryKey, CategoryIcon][] = [
    ['housing', 'house'],
    ['food', 'utensils'],
    ['transport', 'tram-front'],
    ['bills', 'receipt'],
    ['shopping', 'shopping-bag'],
    ['leisure', 'ticket'],
    ['health', 'heart'],
    ['other', 'tag'],
  ]
  const income: [CategoryKey, CategoryIcon][] = [
    ['salary', 'banknote'],
    ['refunds', 'rotate-ccw'],
    ['gifts', 'gift'],
    ['other-income', 'tag'],
  ]
  const asDefault =
    (kind: CategoryKind) =>
    ([key, icon]: [CategoryKey, CategoryIcon]) =>
      testCategory(kind, { key, icon, default: true })
  return [
    ...expense.map(asDefault('EXPENSE')),
    ...income.map(asDefault('INCOME')),
  ]
}

/** An invented category: one of the person's own with the plain tag, unless `overrides` say otherwise. */
export function testCategory(
  kind: CategoryKind,
  overrides: Partial<Category>,
): Category {
  return {
    id: testId(),
    kind,
    default: false,
    icon: 'tag',
    archived: false,
    ...overrides,
  }
}

/** An invented expense of the design canvas' October, unless `overrides` say otherwise. */
export function testTransaction(
  overrides: Partial<Transaction> & Pick<Transaction, 'description'>,
): Transaction {
  return {
    id: testId(),
    type: 'EXPENSE',
    amount: euros(1000),
    occurredOn: '2026-10-22',
    recordedAt: '2026-10-22T20:14:00Z',
    edited: false,
    reversed: false,
    ...overrides,
  }
}

function ok(data: unknown, status = 200): FakeAnswer {
  return { status, data }
}

function problem(status: number, code: string): FakeAnswer {
  return { status, code }
}

export type RequestInit = {
  params?: {
    path?: {
      id?: string
      inviteId?: string
      expenseId?: string
      settlementId?: string
      categoryId?: string
    }
    header?: Record<string, string>
    query?: Record<string, string | number | undefined>
  }
  body?: unknown
}

export type Method = 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE'

/**
 * The API in memory: the health check, `/v1/me` with `user` (401 when it is null), and the
 * accounts, categories, transactions, reports, budgets, receipts, recurring rules, statement imports
 * and groups of that user.
 * What is recorded, edited or reversed shows everywhere it does with the real API: in the lists and
 * reports, the accounts' balances, a group's balances and activity, and the person's share of a
 * group in their own transactions. The money-moving requests need an Idempotency-Key and replay
 * their first answer.
 *
 * The demo runs on it (`openDemo`, ADR-0023), and so do the component tests, where `mockApi` puts it
 * behind the app's API client. Returns `request`, which answers one request, and its state.
 */
export function inMemoryApi({
  user = testUser,
  accounts = [],
  categories = defaultCategories(),
  transactions = [],
  groups = [],
  invites = [],
  groupExpenses = [],
  settlements = [],
  activity = [],
  formerMembers = [],
  groupCategories = [],
  exportFile,
  merchants = {},
  receipts = [],
  recurringRules = [],
  imports = [],
  budgets = [],
}: {
  user?: CurrentUser | null
  accounts?: Account[]
  categories?: Category[]
  transactions?: Transaction[]
  groups?: TestGroup[]
  invites?: TestInvite[]
  groupExpenses?: TestExpense[]
  settlements?: TestSettlement[]
  activity?: TestActivity[]
  formerMembers?: Profile[]
  groupCategories?: TestGroupCategory[]
  /** The CSV file the export answers for a query, instead of the one with the transactions. */
  exportFile?: (query: ExportQuery) => string
  /** Each shop's name and category, by tax ID, as saving its receipts remembered them. */
  merchants?: Record<string, TestMerchant>
  /** Receipts recorded already, each with its transaction among `transactions`. */
  receipts?: Receipt[]
  /** Recurring rules made already, with the day of their next occurrence. */
  recurringRules?: TestRule[]
  /** Statements imported already, each with its transactions among `transactions`. */
  imports?: StatementImport[]
  /** Monthly limits set already, each from a month on. */
  budgets?: TestBudget[]
} = {}) {
  const state = {
    accounts: accounts.map((account) => ({ ...account })),
    categories: categories.map((category) => ({ ...category })),
  }
  const ledger = fakeTransactions(
    transactions,
    state.accounts,
    state.categories,
    testId,
  )
  const mirrorsFake = fakeMirrors(
    ledger,
    state.accounts,
    state.categories,
    testAccount,
    user?.id,
  )
  const groupsFake = fakeGroups(
    groups,
    invites,
    user,
    groupExpenses,
    settlements,
    activity,
    formerMembers,
    groupCategories,
    mirrorsFake.follow,
  )
  const receiptsFake = fakeReceipts(
    ledger,
    state.categories,
    merchants,
    receipts,
    testId,
  )
  const recurringFake = fakeRecurring(ledger, recurringRules, testId)
  const importsFake = fakeImports(
    ledger,
    state.accounts,
    state.categories,
    imports,
    testId,
  )
  const budgetsFake = fakeBudgets(ledger, state.categories, budgets)
  const keys = new Map<string, { request: string; answer: FakeAnswer }>()
  /** Runs `handle` once per Idempotency-Key, as the API's idempotency flow does. */
  const idempotent = (
    path: string,
    init: RequestInit,
    handle: () => FakeAnswer,
  ) => {
    const key = init.params?.header?.['Idempotency-Key']
    if (!key) {
      return problem(400, 'bad_request')
    }
    const request = JSON.stringify([path, init.params?.path, init.body])
    const stored = keys.get(key)
    if (stored !== undefined) {
      return stored.request === request
        ? stored.answer
        : problem(422, 'idempotency_key_reused')
    }
    const answer = handle()
    if (answer.status < 300) {
      keys.set(key, { request, answer })
    }
    return answer
  }

  function get(path: string, init?: RequestInit): FakeAnswer {
    switch (path) {
      case '/v1/health':
        return ok({ status: 'UP' })
      case '/v1/me':
        return user === null ? problem(401, 'unauthenticated') : ok(user)
      // Copies, as JSON from the real API would be: never the objects a later request changes.
      case '/v1/accounts':
        return ok({ items: state.accounts.map((account) => ({ ...account })) })
      case '/v1/categories':
        return ok({
          items: state.categories.map((category) => ({ ...category })),
        })
      case '/v1/transactions':
        return ok(ledger.list(init?.params?.query ?? {}))
      case '/v1/reports/spending':
        return refusing(() => ok(ledger.report(init?.params?.query ?? {})))
      case '/v1/reports/income-allocation':
        return refusing(() => ok(ledger.allocation(init?.params?.query ?? {})))
      case '/v1/budgets':
        return ok(
          budgetsFake.list(
            String(init?.params?.query?.month ?? monthOf(apiToday())),
          ),
        )
      case '/v1/transactions/{id}':
        return refusing(() => ok(ledger.detail(init?.params?.path?.id ?? '')))
      case '/v1/transactions/export':
        return refusing(() => {
          const query = init?.params?.query as ExportQuery
          const file =
            exportFile?.(query) ??
            transactionsCsv(ledger, state.accounts, state.categories, query)
          return ok(new Blob([file], { type: 'text/csv;charset=UTF-8' }))
        })
      case '/v1/invoices/{id}':
        return refusing(() =>
          ok(receiptsFake.get(init?.params?.path?.id ?? '')),
        )
      case '/v1/groups/{id}/mirror':
        return ok(
          mirrorsFake.mirrors.get(init?.params?.path?.id ?? '') ?? {
            enabled: false,
          },
        )
      case '/v1/recurring-rules':
        return ok(recurringFake.list())
      case '/v1/recurring-rules/{id}':
        return refusing(() =>
          ok(recurringFake.get(init?.params?.path?.id ?? '')),
        )
      case '/v1/imports/{id}':
        return refusing(() => ok(importsFake.get(init?.params?.path?.id ?? '')))
    }
    const answer = groupsFake.get(path, init)
    if (answer) {
      return answer
    }
    throw new Error(`Unexpected GET ${path}`)
  }

  function post(path: string, init: RequestInit): FakeAnswer {
    if (path === '/v1/accounts') {
      if (!init.params?.header?.['Idempotency-Key']) {
        return problem(400, 'bad_request')
      }
      const { name, type, openingBalance } = init.body as NewAccount
      const account = testAccount({
        name: name.trim(),
        type,
        balance: openingBalance ?? euros(0),
      })
      state.accounts.push(account)
      return ok(account, 201)
    }
    if (path === '/v1/categories') {
      const { kind, key, name, icon = 'tag' } = init.body as NewCategory
      const called =
        key !== undefined
          ? { key }
          : name !== undefined
            ? { name: name.trim() }
            : undefined
      // A key or a name, one of them.
      if (called === undefined || (key !== undefined && name !== undefined)) {
        return problem(400, 'bad_request')
      }
      if (nameTaken(state.categories, kind, called)) {
        return problem(409, 'category_name_taken')
      }
      const category = testCategory(kind, { ...called, icon })
      state.categories.push(category)
      return ok(category, 201)
    }
    // It writes nothing, so it takes no Idempotency-Key.
    if (path === '/v1/invoices/parse') {
      const { qrCode } = init.body as { qrCode: string }
      return refusing(() => ok(receiptsFake.parse(qrCode)))
    }
    if (path === '/v1/invoices') {
      return idempotent(path, init, () =>
        refusing(() => ok(receiptsFake.create(init.body as NewReceipt), 201)),
      )
    }
    // The file's bytes. It records nothing, so it takes no Idempotency-Key.
    if (path === '/v1/imports') {
      const accountId = String(init.params?.query?.accountId)
      return refusing(() =>
        ok(importsFake.upload(accountId, init.body as Uint8Array), 201),
      )
    }
    if (path === '/v1/imports/{id}/confirm') {
      const { rows } = init.body as { rows: ImportChoice[] }
      return idempotent(path, init, () =>
        refusing(() =>
          ok(importsFake.confirm(init.params?.path?.id ?? '', rows), 202),
        ),
      )
    }
    if (path === '/v1/recurring-rules') {
      return idempotent(path, init, () =>
        refusing(() =>
          ok(recurringFake.create(init.body as NewRecurringRule), 201),
        ),
      )
    }
    if (path === '/v1/transactions') {
      return idempotent(path, init, () =>
        refusing(() => ok(ledger.record(init.body as NewTransaction), 201)),
      )
    }
    if (path === '/v1/transactions/{id}/account') {
      const { accountId } = init.body as { accountId: string }
      return idempotent(path, init, () =>
        refusing(() =>
          ok(ledger.changeAccount(init.params?.path?.id ?? '', accountId)),
        ),
      )
    }
    if (path === '/v1/transactions/{id}/reverse') {
      const { replacement } = (init.body ?? {}) as {
        replacement?: NewTransaction
      }
      return idempotent(path, init, () =>
        refusing(() =>
          ok(ledger.reverse(init.params?.path?.id ?? '', replacement)),
        ),
      )
    }
    if (
      path === '/v1/groups' ||
      path === '/v1/groups/{id}/expenses' ||
      path === '/v1/groups/{id}/expenses/{expenseId}/reverse' ||
      path === '/v1/groups/{id}/settlements' ||
      path === '/v1/groups/{id}/settlements/{settlementId}/reverse'
    ) {
      return idempotent(path, init, () => groupsFake.post(path, init)!)
    }
    const answer = groupsFake.post(path, init)
    if (path === '/v1/groups/{id}/leave' && answer?.status === 204) {
      mirrorsFake.turnOff(init.params?.path?.id ?? '')
    }
    if (answer) {
      return answer
    }
    throw new Error(`Unexpected POST ${path}`)
  }

  function patch(path: string, init: RequestInit): FakeAnswer {
    const id = init.params?.path?.id
    // It can record transactions, so it takes an Idempotency-Key.
    if (path === '/v1/recurring-rules/{id}') {
      return idempotent(path, init, () =>
        refusing(() =>
          ok(recurringFake.update(id ?? '', init.body as RecurringRuleUpdate)),
        ),
      )
    }
    if (path === '/v1/accounts/{id}') {
      const account = state.accounts.find((account) => account.id === id)
      if (account === undefined) {
        return problem(404, 'account_not_found')
      }
      const update = init.body as AccountUpdate
      // As the API: a credit card keeps its type, and no other account becomes one.
      if (
        update.type !== undefined &&
        update.type !== account.type &&
        (update.type === 'CREDIT_CARD' || account.type === 'CREDIT_CARD')
      ) {
        return problem(422, 'account_type_change_refused')
      }
      Object.assign(account, changed(update), {
        ...(update.type !== undefined && { type: update.type }),
      })
      return ok({ ...account })
    }
    if (path === '/v1/categories/{id}') {
      const category = state.categories.find((category) => category.id === id)
      if (category === undefined) {
        return problem(404, 'category_not_found')
      }
      const { icon, key, name, ...update } = init.body as CategoryUpdate
      // A default category keeps its icon, and a key and a name both rename a category.
      if (
        (icon !== undefined && category.default) ||
        (key !== undefined && name !== undefined)
      ) {
        return problem(400, 'bad_request')
      }
      const renamed =
        key !== undefined
          ? { key }
          : name !== undefined
            ? { name: name.trim() }
            : undefined
      const change = { ...changed(update), ...(icon !== undefined && { icon }) }
      const after = { ...category, ...change }
      const others = state.categories.filter((other) => other.id !== id)
      if (
        !after.archived &&
        nameTaken(others, after.kind, renamed ?? category)
      ) {
        return problem(409, 'category_name_taken')
      }
      Object.assign(category, change)
      if (renamed !== undefined) {
        // A known name or a typed one, never both.
        delete category.key
        delete category.name
        Object.assign(category, renamed)
      }
      return ok({ ...category })
    }
    const answer = groupsFake.patch(path, init)
    if (answer) {
      return answer
    }
    throw new Error(`Unexpected PATCH ${path}`)
  }

  function put(path: string, init: RequestInit): FakeAnswer {
    if (path === '/v1/groups/{id}/mirror') {
      return idempotent(path, init, () => {
        const group = groupsFake.state.groups.find(
          ({ id }) => id === init.params?.path?.id,
        )
        return group === undefined
          ? problem(404, 'group_not_found')
          : ok(mirrorsFake.turnOn(group, init.body as GroupMirrorSettings))
      })
    }
    if (path === '/v1/imports/{id}/mapping') {
      return refusing(() =>
        ok(
          importsFake.map(
            init.params?.path?.id ?? '',
            init.body as ImportMapping,
          ),
        ),
      )
    }
    // It moves no money, so it takes no Idempotency-Key.
    if (path === '/v1/budgets/{categoryId}') {
      const { limit } = init.body as { limit: Money }
      return refusing(() =>
        ok(budgetsFake.set(init.params?.path?.categoryId ?? '', limit)),
      )
    }
    throw new Error(`Unexpected PUT ${path}`)
  }

  function remove(path: string, init: RequestInit): FakeAnswer {
    if (path === '/v1/groups/{id}/mirror') {
      return idempotent(path, init, () =>
        ok(mirrorsFake.turnOff(init.params?.path?.id ?? '')),
      )
    }
    if (path === '/v1/imports/{id}') {
      return refusing(() => {
        importsFake.discard(init.params?.path?.id ?? '')
        return { status: 204 }
      })
    }
    if (path === '/v1/budgets/{categoryId}') {
      return refusing(() => {
        budgetsFake.remove(init.params?.path?.categoryId ?? '')
        return { status: 204 }
      })
    }
    const answer = groupsFake.remove(path, init)
    if (answer) {
      return answer
    }
    throw new Error(`Unexpected DELETE ${path}`)
  }

  const handlers = {
    GET: get,
    POST: post,
    PUT: put,
    PATCH: patch,
    DELETE: remove,
  }

  return {
    request: (method: Method, path: string, init: RequestInit = {}) =>
      handlers[method](path, init),
    mirrors: mirrorsFake.mirrors,
    state,
    groups: groupsFake.state,
    groupExpenses: groupsFake.expenses,
    groupSettlements: groupsFake.settlements,
    ledger,
    transactions: ledger.versions,
    receipts: receiptsFake.receipts,
    recurringRules: recurringFake.rules,
    merchants: receiptsFake.merchants,
    imports: importsFake.imports,
    budgets: budgetsFake.limits,
    /** Records a receipt as another device would, without a request from the page. */
    recordReceipt: receiptsFake.create,
  }
}

/** The fake's refusals as problem answers. */
function refusing(handle: () => FakeAnswer): FakeAnswer {
  try {
    return handle()
  } catch (error) {
    if (error instanceof Refused) {
      return problem(error.status, error.code)
    }
    throw error
  }
}

/** What a PATCH body changes, as the API applies it. */
function changed({ name, archived }: { name?: string; archived?: boolean }) {
  return {
    ...(name !== undefined && { name: name.trim() }),
    ...(archived !== undefined && {
      archived,
      archivedAt: archived ? new Date().toISOString() : undefined,
    }),
  }
}

/**
 * As the API's unique index: the name of another active category of the kind, ignoring case, a
 * known name by its English form, so that it is taken in every language.
 */
function nameTaken(
  categories: Category[],
  kind: CategoryKind,
  called: Pick<Category, 'key' | 'name'>,
) {
  const wanted = keptName(called)
  return categories.some(
    (category) =>
      category.kind === kind &&
      !category.archived &&
      keptName(category) === wanted,
  )
}

function keptName({ key, name }: Pick<Category, 'key' | 'name'>) {
  const english = i18n.getFixedT('en')
  return (
    key !== undefined ? english(`categories.names.${key}`) : (name ?? '')
  ).toLowerCase()
}
