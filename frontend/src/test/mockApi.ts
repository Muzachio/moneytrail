import { vi } from 'vitest'
import type { Account, AccountUpdate, NewAccount } from '@/api/accounts'
import type {
  Category,
  CategoryIcon,
  CategoryKey,
  CategoryKind,
  CategoryUpdate,
  NewCategory,
} from '@/api/categories'
import { api } from '@/api/client'
import { i18n } from '@/i18n/i18n'
import type { Problem } from '@/api/problem'
import type { CurrentUser } from '@/api/session'
import type { NewReceipt, Receipt } from '@/api/invoices'
import type { NewRecurringRule, RecurringRuleUpdate } from '@/api/recurring'
import type {
  ExportQuery,
  NewTransaction,
  Transaction,
} from '@/api/transactions'
import type { GroupMirror, GroupMirrorSettings } from '@/api/groupMirror'
import type { Profile } from '@/api/groups'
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
import { fakeReceipts, type TestMerchant } from './fakeReceipts'
import { fakeRecurring, type TestRule } from './fakeRecurring'
import { fakeTransactions, Refused } from './fakeTransactions'

/** An invented user for tests. */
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

type Answer = { data?: unknown; error?: unknown; response: Response }

function ok(data: unknown, status = 200): Answer {
  return { data, response: new Response(null, { status }) }
}

function problem(status: number, code: string): Answer {
  const error: Problem = { title: 'Error', status, code }
  return { error, response: new Response(null, { status }) }
}

function fromFake({ status, data, code }: FakeAnswer): Answer {
  return status < 300 ? ok(data, status) : problem(status, code ?? 'error')
}

/** The byte order mark and the column names: what the API writes for a period without rows. */
export function emptyExport({ language }: ExportQuery) {
  const columns =
    language === 'pt-PT'
      ? 'Data;Tipo;Descrição;Categoria;Conta;Valor;Moeda'
      : 'Date,Type,Description,Category,Account,Amount,Currency'
  return `${String.fromCharCode(0xfeff)}${columns}\r\n`
}

type RequestInit = {
  params?: {
    path?: {
      id: string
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

/**
 * Stands in for the API: the health check, `/v1/me` with `user` (401 when it is null), and the
 * accounts, categories and transactions of that user, with the spending reports on them, kept in
 * memory so that what a test adds, renames, archives, records or reverses shows up in the next
 * list and report, as with the real API, and the groups the user is in with their invite links,
 * expenses and payments (`fakeGroups`). The money-moving POSTs need an Idempotency-Key and replay
 * their first answer for the same request.
 *
 * Returns the spies, to check what was sent or to make one call fail with `mockImplementationOnce`,
 * and the fake's state.
 */
export function mockApi({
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
  exportFile = emptyExport,
  merchants = {},
  receipts = [],
  recurringRules = [],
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
  /** The CSV file the export answers for a query: only the column names unless a test says. */
  exportFile?: (query: ExportQuery) => string
  /** Each shop's name and category, by tax ID, as saving its receipts remembered them. */
  merchants?: Record<string, TestMerchant>
  /** Receipts recorded already, each with its transaction among `transactions`. */
  receipts?: Receipt[]
  /** Recurring rules made already, with the day of their next occurrence. */
  recurringRules?: TestRule[]
} = {}) {
  const state = {
    accounts: accounts.map((account) => ({ ...account })),
    categories: categories.map((category) => ({ ...category })),
  }
  const groupsFake = fakeGroups(
    groups,
    invites,
    user,
    groupExpenses,
    settlements,
    activity,
    formerMembers,
    groupCategories,
  )
  const ledger = fakeTransactions(
    transactions,
    state.accounts,
    state.categories,
    testId,
  )
  const receiptsFake = fakeReceipts(
    ledger,
    state.categories,
    merchants,
    receipts,
    testId,
  )
  const recurringFake = fakeRecurring(ledger, recurringRules, testId)
  const keys = new Map<string, { request: string; answer: Answer }>()
  /**
   * Each group's mirror in the person's ledger (#94): turning it on opens a group account with the
   * person's balance in the group, as the API does, and turning it off archives it.
   */
  const mirrors = new Map<string, GroupMirror>()
  const turnOnMirror = (groupId: string, settings: GroupMirrorSettings) => {
    const group = groupsFake.state.groups.find(({ id }) => id === groupId)
    if (group === undefined) {
      return problem(404, 'group_not_found')
    }
    const existing = state.accounts.find(
      (account) => account.type === 'GROUP' && account.groupId === groupId,
    )
    const groupAccount =
      existing ??
      testAccount({
        name: group.name,
        type: 'GROUP',
        groupId,
        balance: group.myBalance,
      })
    if (existing === undefined) {
      state.accounts.push(groupAccount)
    }
    Object.assign(groupAccount, { archived: false, archivedAt: undefined })
    const mirror = {
      enabled: true,
      categoryId: settings.categoryId,
      accountId: settings.accountId,
      groupAccountId: groupAccount.id,
    }
    mirrors.set(groupId, mirror)
    return ok(mirror)
  }
  const turnOffMirror = (groupId: string) => {
    const mirror = mirrors.get(groupId)
    const groupAccount = state.accounts.find(
      (account) => account.id === mirror?.groupAccountId,
    )
    if (groupAccount !== undefined) {
      Object.assign(groupAccount, {
        archived: true,
        archivedAt: '2026-06-03T12:00:00Z',
        balance: euros(0),
      })
    }
    mirrors.set(groupId, { enabled: false })
    return ok({ enabled: false })
  }

  /** Runs `handle` once per Idempotency-Key, as the API's idempotency flow does. */
  const idempotent = (
    path: string,
    init: RequestInit,
    handle: () => Answer,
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
    if (answer.response.ok) {
      keys.set(key, { request, answer })
    }
    return answer
  }

  const get = vi.spyOn(api, 'GET').mockImplementation((async (
    path: string,
    init?: RequestInit,
  ) => {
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
      case '/v1/transactions/{id}':
        return refusing(() => ok(ledger.detail(init?.params?.path?.id ?? '')))
      case '/v1/transactions/export':
        return ok(
          new Blob([exportFile(init?.params?.query as ExportQuery)], {
            type: 'text/csv;charset=UTF-8',
          }),
        )
      case '/v1/invoices/{id}':
        return refusing(() =>
          ok(receiptsFake.get(init?.params?.path?.id ?? '')),
        )
      case '/v1/groups/{id}/mirror':
        return ok(
          mirrors.get(init?.params?.path?.id ?? '') ?? { enabled: false },
        )
      case '/v1/recurring-rules':
        return ok(recurringFake.list())
      case '/v1/recurring-rules/{id}':
        return refusing(() =>
          ok(recurringFake.get(init?.params?.path?.id ?? '')),
        )
    }
    const answer = groupsFake.get(path, init)
    if (answer) {
      return fromFake(answer)
    }
    throw new Error(`Unexpected GET ${path}`)
  }) as never)

  const post = vi.spyOn(api, 'POST').mockImplementation((async (
    path: string,
    init: RequestInit,
  ) => {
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
    // A share of a group moves to another account (#94). The API replaces the entry with a new one;
    // here the version keeps its id, which is all the panel needs.
    if (path === '/v1/transactions/{id}/account') {
      return idempotent(path, init, () => {
        const id = init.params?.path?.id ?? ''
        const { accountId } = init.body as { accountId: string }
        const version = ledger.versions.find((found) => found.id === id)
        if (version?.group === undefined) {
          return problem(422, 'account_change_refused')
        }
        if (version.type === 'TRANSFER') {
          const field =
            version.fromAccountId === version.group.groupAccountId
              ? 'toAccountId'
              : 'fromAccountId'
          version[field] = accountId
        } else {
          version.accountId = accountId
        }
        return ok(ledger.detail(id))
      })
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
      return idempotent(path, init, () =>
        fromFake(groupsFake.post(path, init)!),
      )
    }
    const answer = groupsFake.post(path, init)
    if (answer) {
      return fromFake(answer)
    }
    throw new Error(`Unexpected POST ${path}`)
  }) as never)

  const patch = vi.spyOn(api, 'PATCH').mockImplementation((async (
    path: string,
    init: RequestInit,
  ) => {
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
      return fromFake(answer)
    }
    throw new Error(`Unexpected PATCH ${path}`)
  }) as never)

  const put = vi.spyOn(api, 'PUT').mockImplementation((async (
    path: string,
    init: RequestInit,
  ) => {
    if (path === '/v1/groups/{id}/mirror') {
      return idempotent(path, init, () =>
        turnOnMirror(
          init.params?.path?.id ?? '',
          init.body as GroupMirrorSettings,
        ),
      )
    }
    throw new Error(`Unexpected PUT ${path}`)
  }) as never)

  const remove = vi.spyOn(api, 'DELETE').mockImplementation((async (
    path: string,
    init: RequestInit,
  ) => {
    if (path === '/v1/groups/{id}/mirror') {
      return idempotent(path, init, () =>
        turnOffMirror(init.params?.path?.id ?? ''),
      )
    }
    const answer = groupsFake.remove(path, init)
    if (answer) {
      return fromFake(answer)
    }
    throw new Error(`Unexpected DELETE ${path}`)
  }) as never)

  return {
    get,
    post,
    put,
    patch,
    remove,
    mirrors,
    state,
    groups: groupsFake.state,
    groupExpenses: groupsFake.expenses,
    groupSettlements: groupsFake.settlements,
    ledger,
    transactions: ledger.versions,
    receipts: receiptsFake.receipts,
    recurringRules: recurringFake.rules,
    merchants: receiptsFake.merchants,
    /** Records a receipt as another device would, without a request from the page. */
    recordReceipt: receiptsFake.create,
  }
}

/** The fake's refusals as problem answers. */
function refusing(handle: () => Answer): Answer {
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
      archivedAt: archived ? '2026-06-03T12:00:00Z' : undefined,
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
