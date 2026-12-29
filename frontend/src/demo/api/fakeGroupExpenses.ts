import type {
  GroupEntry,
  GroupExpense,
  GroupExpenseCategory,
  GroupExpenseDetail,
  GroupTrailStep,
  NewGroupExpense,
  Settlement,
} from '@/api/groupExpenses'
import type {
  GroupCategory,
  GroupCategoryUpdate,
  NewGroupCategory,
} from '@/api/groupCategories'
import { divide, type SplitMethod } from '@/lib/splits'
import type { FakeAnswer } from './fakeGroups'

/** An invented expense of a group, as the fake keeps it: one version, and the group it is in. */
export type TestExpense = GroupExpense & { groupId: string }

/** An invented category of a group's own (#132), and the group it is in. */
export type TestGroupCategory = GroupCategory & { groupId: string }

/** An invented payment between two members of a group. */
export type TestSettlement = Settlement & { groupId: string }

/** What a request did in a group: recorded an entry, reversed one, or replaced one by another. */
export type GroupChange = {
  type: 'EXPENSE' | 'SETTLEMENT'
  reversed?: TestExpense | TestSettlement
  recorded?: TestExpense | TestSettlement
}

/** What an entry was for one member: how much they paid, and their share or what they were paid. */
export function sharesOf(
  entry: TestExpense | TestSettlement,
  member: string | undefined,
) {
  const amount = entry.amount.amountMinor
  return 'split' in entry
    ? {
        paid: entry.paidBy === member ? amount : 0,
        share:
          entry.split.members.find(({ userId }) => userId === member)?.share
            .amountMinor ?? 0,
      }
    : {
        paid: entry.from === member ? amount : 0,
        share: entry.to === member ? amount : 0,
      }
}

let clock = Date.parse('2026-11-14T12:00:00Z')

/** One minute after the last one: invented versions keep the order a test makes them in. */
function nextInstant() {
  clock += 60_000
  return new Date(clock).toISOString()
}

/** The split as the API keeps it: each member's input and share, in id order. */
function splitOf(
  amountMinor: number,
  currency: string,
  method: SplitMethod,
  members: readonly { userId: string; value?: number }[],
) {
  const result = divide(
    BigInt(amountMinor),
    method,
    members.map(({ userId, value }) => ({
      member: userId,
      value: BigInt(value ?? 1),
    })),
  )
  if (!result.ok) {
    return result
  }
  return {
    ok: true as const,
    split: {
      method,
      members: result.shares.map(({ member, value, share }) => ({
        userId: member,
        value: Number(value),
        share: { amountMinor: Number(share), currency },
      })),
    },
  }
}

/**
 * An invented expense of `groupId`, split as the API would: `members` are the people in it, with
 * their shares, percentages or amounts unless the split is equal.
 */
export function testExpense(
  groupId: string,
  {
    amount,
    members,
    method = 'EQUALLY',
    currency = 'EUR',
    category,
    groupCategory,
    ...overrides
  }: {
    amount: number
    paidBy: string
    members: { userId: string; value?: number }[]
    method?: SplitMethod
    currency?: string
    category?: GroupExpenseCategory
    /** One of the group's own categories, instead of `category`. */
    groupCategory?: GroupCategory
  } & Partial<
    Pick<
      GroupExpense,
      | 'id'
      | 'description'
      | 'occurredOn'
      | 'recordedBy'
      | 'recordedAt'
      | 'edited'
    >
  >,
): TestExpense {
  const split = splitOf(amount, currency, method, members)
  if (!split.ok) {
    throw new Error(
      `An invented expense with a split the API refuses: ${split.error}`,
    )
  }
  return {
    id: crypto.randomUUID(),
    groupId,
    amount: { amountMinor: amount, currency },
    description: 'Dinner',
    occurredOn: '2026-11-14',
    ...(groupCategory === undefined
      ? { category: category ?? 'food' }
      : {
          groupCategory: {
            id: groupCategory.id,
            name: groupCategory.name,
            icon: groupCategory.icon,
          },
        }),
    split: split.split,
    recordedBy: overrides.paidBy,
    recordedAt: nextInstant(),
    edited: false,
    reversed: false,
    ...overrides,
  }
}

/** Another active category of the group already has the name, ignoring case. */
function nameTakenIn(
  categories: readonly TestGroupCategory[],
  group: Group,
  name: string,
  except: string | undefined,
) {
  return categories.some(
    (category) =>
      category.groupId === group.id &&
      category.id !== except &&
      !category.archived &&
      category.name.toLowerCase() === name.toLowerCase(),
  )
}

/** An invented payment from one member to another. */
export function testSettlement(
  groupId: string,
  overrides: Pick<Settlement, 'from' | 'to'> & { amount: number } & Partial<
      Pick<Settlement, 'id' | 'occurredOn' | 'recordedAt'>
    >,
): TestSettlement {
  const { amount, ...rest } = overrides
  return {
    id: crypto.randomUUID(),
    groupId,
    amount: { amountMinor: amount, currency: 'EUR' },
    occurredOn: '2026-11-16',
    recordedBy: overrides.from,
    recordedAt: nextInstant(),
    edited: false,
    reversed: false,
    ...rest,
  }
}

type Group = {
  id: string
  currency: string
  archived: boolean
  members: { userId: string }[]
}

/**
 * The expenses part of the fake API: each version of each expense with the trail it belongs to,
 * recorded, reversed and edited as the real API does it, and the group's payments for its list.
 * `changed` hears of everything a request records or reverses.
 */
export function fakeGroupExpenses(
  expenses: readonly TestExpense[],
  settlements: readonly TestSettlement[],
  groupCategories: readonly TestGroupCategory[],
  changed: (groupId: string, change: GroupChange) => void,
) {
  const state = {
    categories: groupCategories.map((category) => ({ ...category })),
    versions: expenses.map((expense) => ({ ...expense })),
    settlements: settlements.map((settlement) => ({ ...settlement })),
    /** The trail of each expense, by the id of its first version. */
    trails: new Map<string, GroupTrailStep[]>(),
    /** Which expense each version belongs to: the id of its first version. */
    roots: new Map<string, string>(),
  }
  const nameTaken = (group: Group, name: string, except: string | undefined) =>
    nameTakenIn(state.categories, group, name, except)
  for (const version of state.versions) {
    state.roots.set(version.id, version.id)
    state.trails.set(version.id, [step(version, 'RECORDED')])
  }

  function step(
    version: GroupExpense,
    action: GroupTrailStep['action'],
    reversed?: GroupExpense,
    by?: string,
  ): GroupTrailStep {
    return reversed === undefined
      ? {
          entryId: version.id,
          action,
          amount: { ...version.amount },
          ...categoryOf(version),
          recordedBy: version.recordedBy,
          recordedAt: version.recordedAt,
        }
      : {
          entryId: crypto.randomUUID(),
          action,
          amount: { ...reversed.amount },
          ...categoryOf(reversed),
          recordedBy: by ?? reversed.recordedBy,
          recordedAt: new Date().toISOString(),
          reversesEntryId: reversed.id,
        }
  }

  /** A version's category as the API sends it: a known key, or the group's own, never both. */
  function categoryOf(
    version: GroupExpense,
  ): Pick<GroupTrailStep, 'category' | 'groupCategory'> {
    return version.groupCategory === undefined
      ? { category: version.category }
      : { groupCategory: { ...version.groupCategory } }
  }

  /**
   * The category a new version picks, checked as the API does: a group's own must be active, or the
   * one of the version a correction replaces.
   */
  function chosen(
    group: Group,
    body: NewGroupExpense,
    replaced: TestExpense | undefined,
  ): Pick<GroupExpense, 'category' | 'groupCategory'> | FakeAnswer {
    if (
      (body.category === undefined) ===
      (body.groupCategoryId === undefined)
    ) {
      return { status: 400, code: 'bad_request' }
    }
    if (body.groupCategoryId === undefined) {
      return { category: body.category }
    }
    const own = state.categories.find(
      (category) =>
        category.id === body.groupCategoryId && category.groupId === group.id,
    )
    if (own === undefined) {
      return { status: 422, code: 'group_category_not_found' }
    }
    if (own.archived && replaced?.groupCategory?.id !== own.id) {
      return { status: 422, code: 'group_category_archived' }
    }
    return { groupCategory: { id: own.id, name: own.name, icon: own.icon } }
  }

  const copy = ({ groupId, ...expense }: TestExpense): GroupExpense => {
    void groupId
    return structuredClone(expense)
  }
  const isMember = (group: Group, userId: string) =>
    group.members.some((member) => member.userId === userId)
  const find = (group: Group, expenseId: string | undefined) =>
    state.versions.find(
      (version) => version.id === expenseId && version.groupId === group.id,
    )
  const detail = (version: TestExpense): GroupExpenseDetail => {
    const root = state.roots.get(version.id)!
    const trail = state.trails.get(root)!
    const current = state.versions.find(
      (other) => state.roots.get(other.id) === root && !other.reversed,
    )
    return {
      expense: copy(version),
      trail: structuredClone(trail),
      ...(current && { currentId: current.id }),
    }
  }

  /** Checks a new expense or a replacement as the API does, and records it. */
  function record(
    group: Group,
    body: NewGroupExpense,
    me: string,
    edited: boolean,
    replaced?: TestExpense,
  ): TestExpense | FakeAnswer {
    if (
      !isMember(group, body.paidBy) ||
      body.split.members.some(({ userId }) => !isMember(group, userId))
    ) {
      return { status: 422, code: 'member_not_found' }
    }
    if (body.amount.currency !== group.currency) {
      return { status: 422, code: 'currency_mismatch' }
    }
    const split = splitOf(
      body.amount.amountMinor,
      body.amount.currency,
      body.split.method,
      body.split.members,
    )
    if (!split.ok) {
      return { status: 422, code: split.error }
    }
    const category = chosen(group, body, replaced)
    if ('status' in category) {
      return category
    }
    const version: TestExpense = {
      id: crypto.randomUUID(),
      groupId: group.id,
      amount: { ...body.amount },
      occurredOn: body.occurredOn,
      description: body.description.trim(),
      ...category,
      paidBy: body.paidBy,
      split: split.split,
      recordedBy: me,
      recordedAt: new Date().toISOString(),
      edited,
      reversed: false,
    }
    state.versions.push(version)
    return version
  }

  return {
    state,

    list(group: Group, query: { cursor?: string; limit?: number }): FakeAnswer {
      const entries: (GroupEntry & { sort: [string, string] })[] = [
        ...state.versions
          .filter(
            (version) => version.groupId === group.id && !version.reversed,
          )
          .map((version) => ({
            type: 'EXPENSE' as const,
            expense: copy(version),
            sort: [version.occurredOn, version.recordedAt] as [string, string],
          })),
        ...state.settlements
          .filter(
            (settlement) =>
              settlement.groupId === group.id && !settlement.reversed,
          )
          .map(({ groupId, ...settlement }) => {
            void groupId
            return {
              type: 'SETTLEMENT' as const,
              settlement: structuredClone(settlement),
              sort: [settlement.occurredOn, settlement.recordedAt] as [
                string,
                string,
              ],
            }
          }),
      ].sort((a, b) =>
        a.sort[0] === b.sort[0]
          ? b.sort[1].localeCompare(a.sort[1])
          : b.sort[0].localeCompare(a.sort[0]),
      )
      // The real cursor is opaque; an offset is enough for a list nobody changes while paging.
      const start = Number(query.cursor ?? 0)
      const limit = Number(query.limit ?? 50)
      const page = entries
        .slice(start, start + limit)
        .map(({ sort, ...entry }) => {
          void sort
          return entry
        })
      return {
        status: 200,
        data: {
          items: page,
          ...(start + limit < entries.length && {
            nextCursor: String(start + limit),
          }),
        },
      }
    },

    create(group: Group, body: NewGroupExpense, me: string): FakeAnswer {
      if (group.archived) {
        return { status: 409, code: 'group_archived' }
      }
      const version = record(group, body, me, false)
      if (!('id' in version)) {
        return version
      }
      state.roots.set(version.id, version.id)
      state.trails.set(version.id, [step(version, 'RECORDED')])
      changed(group.id, { type: 'EXPENSE', recorded: version })
      return { status: 201, data: copy(version) }
    },

    /**
     * `GET /v1/groups/{id}/spending` (#133): the expenses in effect of `month`, or of every month,
     * summed by category or by month with `me`'s shares, as the API does it.
     */
    spending(
      group: Group,
      query: { month?: string; groupBy?: 'category' | 'month' },
      me: string | undefined,
    ): FakeAnswer {
      const currency = group.currency
      const money = (amountMinor: number) => ({ amountMinor, currency })
      const expenses = state.versions.filter(
        (version) =>
          version.groupId === group.id &&
          !version.reversed &&
          (query.month === undefined ||
            version.occurredOn.startsWith(query.month)),
      )
      const mine = (expense: TestExpense) =>
        expense.split.members.find(({ userId }) => userId === me)?.share
          .amountMinor ?? 0
      const spending = expenses.reduce(
        (sum, e) => sum + e.amount.amountMinor,
        0,
      )
      const myShare = expenses.reduce((sum, e) => sum + mine(e), 0)
      if (query.groupBy === 'month') {
        const months = [
          ...new Set(expenses.map((e) => e.occurredOn.slice(0, 7))),
        ].sort()
        const all =
          query.month !== undefined
            ? [query.month]
            : months.length === 0
              ? []
              : monthsBetween(months[0], months[months.length - 1])
        return {
          status: 200,
          data: {
            spending: money(spending),
            myShare: money(myShare),
            months: all.map((month) => {
              const of = expenses.filter((e) => e.occurredOn.startsWith(month))
              return {
                month,
                spending: money(
                  of.reduce((s, e) => s + e.amount.amountMinor, 0),
                ),
                myShare: money(of.reduce((s, e) => s + mine(e), 0)),
              }
            }),
          },
        }
      }
      const byCategory = new Map<
        string,
        {
          category?: GroupExpense['category']
          groupCategory?: GroupExpense['groupCategory']
          spending: number
          myShare: number
        }
      >()
      for (const expense of expenses) {
        const own = expense.groupCategory
        const key = own ? `own:${own.id}` : `key:${expense.category}`
        const now = own
          ? state.categories.find(({ id }) => id === own.id)
          : undefined
        const part = byCategory.get(key) ?? {
          ...(own
            ? {
                groupCategory: now
                  ? { id: now.id, name: now.name, icon: now.icon }
                  : own,
              }
            : { category: expense.category }),
          spending: 0,
          myShare: 0,
        }
        part.spending += expense.amount.amountMinor
        part.myShare += mine(expense)
        byCategory.set(key, part)
      }
      return {
        status: 200,
        data: {
          spending: money(spending),
          myShare: money(myShare),
          categories: [...byCategory.values()]
            .sort((a, b) => b.spending - a.spending)
            .map(({ spending: total, myShare: share, ...category }) => ({
              ...category,
              spending: money(total),
              myShare: money(share),
            })),
        },
      }
    },

    categories(group: Group): FakeAnswer {
      return {
        status: 200,
        data: {
          items: state.categories
            .filter((category) => category.groupId === group.id)
            .map(({ groupId, ...category }) => {
              void groupId
              return { ...category }
            }),
        },
      }
    },

    createCategory(group: Group, body: NewGroupCategory): FakeAnswer {
      if (group.archived) {
        return { status: 409, code: 'group_archived' }
      }
      const name = body.name.trim()
      if (nameTaken(group, name, undefined)) {
        return { status: 409, code: 'group_category_name_taken' }
      }
      const category: TestGroupCategory = {
        id: crypto.randomUUID(),
        groupId: group.id,
        name,
        icon: body.icon ?? 'tag',
        archived: false,
      }
      state.categories.push(category)
      const { groupId, ...created } = category
      void groupId
      return { status: 201, data: created }
    },

    updateCategory(
      group: Group,
      categoryId: string | undefined,
      change: GroupCategoryUpdate,
    ): FakeAnswer {
      if (group.archived) {
        return { status: 409, code: 'group_archived' }
      }
      const category = state.categories.find(
        ({ id, groupId }) => id === categoryId && groupId === group.id,
      )
      if (category === undefined) {
        return { status: 404, code: 'group_category_not_found' }
      }
      const name = change.name?.trim() ?? category.name
      const archived = change.archived ?? category.archived
      if (!archived && nameTaken(group, name, category.id)) {
        return { status: 409, code: 'group_category_name_taken' }
      }
      Object.assign(category, {
        name,
        archived,
        ...(change.icon !== undefined && { icon: change.icon }),
      })
      // Expenses show the category as it is now, as the API does.
      for (const version of state.versions) {
        if (version.groupCategory?.id === category.id) {
          version.groupCategory = {
            id: category.id,
            name: category.name,
            icon: category.icon,
          }
        }
      }
      const { groupId, ...updated } = category
      void groupId
      return { status: 200, data: { ...updated } }
    },

    detail(group: Group, expenseId: string | undefined): FakeAnswer {
      const version = find(group, expenseId)
      return version === undefined
        ? { status: 404, code: 'group_expense_not_found' }
        : { status: 200, data: detail(version) }
    },

    reverse(
      group: Group,
      expenseId: string | undefined,
      replacement: NewGroupExpense | undefined,
      me: string,
    ): FakeAnswer {
      const version = find(group, expenseId)
      if (version === undefined) {
        return { status: 404, code: 'group_expense_not_found' }
      }
      if (group.archived) {
        return { status: 409, code: 'group_archived' }
      }
      if (version.reversed) {
        return { status: 409, code: 'group_expense_already_reversed' }
      }
      const root = state.roots.get(version.id)!
      let correction: TestExpense | undefined
      if (replacement !== undefined) {
        const recorded = record(group, replacement, me, true, version)
        if (!('id' in recorded)) {
          return recorded
        }
        correction = recorded
      }
      version.reversed = true
      const trail = state.trails.get(root)!
      trail.push(step(version, 'REVERSED', version, me))
      if (correction !== undefined) {
        state.roots.set(correction.id, root)
        trail.push(step(correction, 'CORRECTED'))
      }
      changed(group.id, {
        type: 'EXPENSE',
        reversed: version,
        recorded: correction,
      })
      return { status: 200, data: detail(correction ?? version) }
    },
  }
}

/** Every month from `first` to `last`, both `YYYY-MM`, oldest first. */
function monthsBetween(first: string, last: string): string[] {
  const months: string[] = []
  let [year, month] = first.split('-').map(Number)
  for (;;) {
    const text = `${year}-${String(month).padStart(2, '0')}`
    months.push(text)
    if (text === last) {
      return months
    }
    month += 1
    if (month === 13) {
      month = 1
      year += 1
    }
  }
}
