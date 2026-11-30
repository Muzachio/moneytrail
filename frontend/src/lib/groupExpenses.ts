import { type LucideIcon, Tag } from 'lucide-react'
import type { TFunction } from 'i18next'
import type { CategoryIcon } from '@/api/categories'
import type { GroupCategoryLabel } from '@/api/groupCategories'
import type {
  GroupExpense,
  GroupExpenseCategory,
  NewGroupExpense,
  Settlement,
} from '@/api/groupExpenses'
import type { GroupMember } from '@/api/groups'
import { ApiError } from '@/api/problem'
import { categoryIcons, naming } from '@/lib/categories'
import type { Money } from '@/lib/money'

/**
 * The categories the app knows for a group expense (`GroupExpenseCategory` in the spec, #132), each
 * with its fixed icon (`KnownExpenseCategory` in the API, ADR-0016), in the order the dialog offers
 * them: the eight default expense categories, then the rest behind "More". Their names are
 * `categories.names.<key>`, as for a person's categories. `satisfies` makes the build fail when the
 * spec adds or drops a key and this list does not.
 */
export const groupExpenseCategoryIcons = {
  housing: 'house',
  food: 'utensils',
  transport: 'tram-front',
  bills: 'receipt',
  shopping: 'shopping-bag',
  leisure: 'ticket',
  health: 'heart',
  other: 'tag',
  groceries: 'shopping-cart',
  restaurants: 'utensils-crossed',
  rent: 'key-round',
  'condo-fees': 'building',
  electricity: 'zap',
  water: 'droplet',
  gas: 'flame',
  'phone-internet': 'smartphone',
  subscriptions: 'repeat',
  fuel: 'fuel',
  tolls: 'car',
  insurance: 'shield',
  pharmacy: 'pill',
  'personal-care': 'sparkles',
  clothes: 'shirt',
  gym: 'dumbbell',
  education: 'graduation-cap',
  kids: 'baby',
  pets: 'paw-print',
  travel: 'plane',
  'gifts-given': 'gift',
  taxes: 'landmark',
} satisfies Record<GroupExpenseCategory, CategoryIcon>

export const groupExpenseCategories = Object.keys(
  groupExpenseCategoryIcons,
) as GroupExpenseCategory[]

/** The default expense categories, which the dialog shows first. */
export const defaultGroupCategories = groupExpenseCategories.slice(0, 8)

/** The other categories the app knows, which the dialog keeps behind "More". */
export const moreGroupCategories = groupExpenseCategories.slice(8)

/**
 * The ones "More" shows first, which groups use most: a shared home's groceries, rent and
 * electricity, a trip's restaurants and travel, and gifts. A second "More" shows the rest, so the
 * dialog grows from 8 to 14 categories before it shows all 30.
 */
export const commonGroupCategories: readonly GroupExpenseCategory[] = [
  'groceries',
  'restaurants',
  'rent',
  'electricity',
  'travel',
  'gifts-given',
]

/** The rest, shown by the second "More", in the API's order. */
export const otherGroupCategories = moreGroupCategories.filter(
  (category) => !commonGroupCategories.includes(category),
)

/** How much of "More" is open: none, the common ones, or all of them. */
export type MoreShown = 0 | 1 | 2

/** How much of "More" shows a known category, opened when the dialog starts with it picked. */
export function moreShownFor(category: string | undefined): MoreShown {
  if ((commonGroupCategories as readonly string[]).includes(category ?? '')) {
    return 1
  }
  return (otherGroupCategories as readonly string[]).includes(category ?? '')
    ? 2
    : 0
}

export function isKnownGroupCategory(
  key: unknown,
): key is GroupExpenseCategory {
  return (
    typeof key === 'string' && Object.hasOwn(groupExpenseCategoryIcons, key)
  )
}

/**
 * What a group expense, a step of its trail or an activity item says it was for: a category the
 * app knows, or one of the group's own, with its name and icon. One of the two.
 */
export type ExpenseCategoryRef = {
  category?: GroupExpenseCategory
  groupCategory?: GroupCategoryLabel
}

/**
 * The icon of an expense's category: a known one's fixed icon, or the one the group's own has. A
 * key or an icon added to the API later shows as the tag.
 */
export function expenseCategoryIcon(ref: ExpenseCategoryRef): LucideIcon {
  if (ref.groupCategory !== undefined) {
    return Object.hasOwn(categoryIcons, ref.groupCategory.icon)
      ? categoryIcons[ref.groupCategory.icon]
      : Tag
  }
  return isKnownGroupCategory(ref.category)
    ? categoryIcons[groupExpenseCategoryIcons[ref.category]]
    : Tag
}

/**
 * The name of an expense's category: a known one's in the current language, or the group's own as
 * it was typed. A key added to the API later shows as itself.
 */
export function expenseCategoryName(
  ref: ExpenseCategoryRef,
  t: TFunction,
): string {
  if (ref.groupCategory !== undefined) {
    return ref.groupCategory.name
  }
  return groupCategoryName(ref.category ?? '', t)
}

/** The name of a category the app knows, in the current language; an unknown key as itself. */
export function groupCategoryName(category: string, t: TFunction): string {
  return isKnownGroupCategory(category)
    ? t(`categories.names.${category}`)
    : category
}

/**
 * The message for an error about a group category's name, shown at the name field: one the group
 * has already, or one the app knows, which the person should pick from the list instead.
 */
export function groupCategoryNameError(
  error: unknown,
  t: TFunction,
): string | undefined {
  if (!(error instanceof ApiError)) {
    return undefined
  }
  if (error.code === 'group_category_name_taken') {
    return t('groupCategories.nameTaken')
  }
  if (error.code === 'group_category_name_known') {
    return t('groupCategories.nameKnown')
  }
  return undefined
}

/**
 * A name typed in the language the app shows that is one of the categories it knows: the API only
 * knows the English names (ADR-0016), so "Supermercado" is caught here, before asking it.
 */
export function isKnownExpenseName(name: string, t: TFunction): boolean {
  return 'key' in naming('EXPENSE', name, t)
}

/**
 * How the dialog's category field names a choice, a single string for its radio buttons: a known
 * key as it is, a group's own category as `group:` and its id. No key has a colon.
 */
export function categoryChoice(ref: ExpenseCategoryRef): string {
  if (ref.groupCategory !== undefined) {
    return `group:${ref.groupCategory.id}`
  }
  return ref.category ?? ''
}

/** What the API takes for a choice of the dialog's category field (see `categoryChoice`). */
export function chosenCategory(
  choice: string,
): Pick<NewGroupExpense, 'category' | 'groupCategoryId'> {
  return choice.startsWith('group:')
    ? { groupCategoryId: choice.slice('group:'.length) }
    : { category: choice as GroupExpenseCategory }
}

/**
 * How the group's pages call a person: "You" for the signed-in person, a member by name, and
 * someone who left, whom the group no longer lists, as a former member.
 */
export function memberNames(
  members: readonly GroupMember[],
  me: string | undefined,
  t: TFunction,
) {
  const byId = new Map(members.map((member) => [member.userId, member]))
  return {
    /** "You", "Rita", or "A former member": as the subject, or a label. */
    name: (userId: string) =>
      userId === me
        ? t('group.you')
        : (byId.get(userId)?.name ?? t('groupExpenses.formerMember')),
    /** "you" ("ti" in Portuguese) after a preposition: "Edited by you", "Editada por ti". */
    objectName: (userId: string) =>
      userId === me
        ? t('groupExpenses.youObject')
        : (byId.get(userId)?.name ?? t('groupExpenses.formerMember')),
    /** The member, for an avatar; someone who left has none. */
    member: (userId: string) => byId.get(userId),
  }
}

/** "Rita paid · by shares", "You paid · equally among 3": the second line of an expense's row. */
export function paidLine(
  expense: GroupExpense,
  names: ReturnType<typeof memberNames>,
  me: string | undefined,
  t: TFunction,
) {
  const payer =
    expense.paidBy === me
      ? t('groupExpenses.row.youPaid')
      : t('groupExpenses.row.paid', { name: names.name(expense.paidBy) })
  const split =
    expense.split.method === 'EQUALLY'
      ? t('groupExpenses.row.split.EQUALLY', {
          count: expense.split.members.length,
        })
      : t(`groupExpenses.row.split.${expense.split.method}`)
  return `${payer} · ${split}`
}

/** What an expense is to the signed-in person, for the second line of its row. */
export type MyPart =
  | { kind: 'lent'; amount: Money }
  | { kind: 'share'; amount: Money }
  | { kind: 'none' }

/**
 * "You lent €40.00" when the person paid for others too, "Your share €21.00" when they owe a part
 * of it, "Not involved" otherwise, as in the design canvas.
 */
export function myPart(expense: GroupExpense, me: string | undefined): MyPart {
  const mine =
    expense.split.members.find((member) => member.userId === me)?.share
      .amountMinor ?? 0
  const currency = expense.amount.currency
  if (expense.paidBy === me) {
    const lent = expense.amount.amountMinor - mine
    return lent > 0
      ? { kind: 'lent', amount: { amountMinor: lent, currency } }
      : { kind: 'share', amount: { amountMinor: mine, currency } }
  }
  return mine > 0
    ? { kind: 'share', amount: { amountMinor: mine, currency } }
    : { kind: 'none' }
}

/** The body that would record `expense` as it is: an edit starts from it. */
export function asNewGroupExpense(expense: GroupExpense): NewGroupExpense {
  return {
    amount: { ...expense.amount },
    occurredOn: expense.occurredOn,
    description: expense.description,
    ...chosenCategory(categoryChoice(expense)),
    paidBy: expense.paidBy,
    split: {
      method: expense.split.method,
      members: expense.split.members.map(({ userId, value }) =>
        expense.split.method === 'EQUALLY' ? { userId } : { userId, value },
      ),
    },
  }
}

/** Whether two expenses would be recorded the same: an edit that changes nothing is not sent. */
export function sameGroupExpense(a: NewGroupExpense, b: NewGroupExpense) {
  // Field by field, so neither the order of the keys nor that of the members counts.
  const normal = (expense: NewGroupExpense) =>
    JSON.stringify([
      expense.amount.amountMinor,
      expense.amount.currency,
      expense.occurredOn,
      expense.description,
      expense.category ?? null,
      expense.groupCategoryId ?? null,
      expense.paidBy,
      expense.split.method,
      expense.split.members
        .toSorted((x, y) =>
          x.userId < y.userId ? -1 : x.userId > y.userId ? 1 : 0,
        )
        .map(({ userId, value }) => [userId, value ?? null]),
    ])
  return normal(a) === normal(b)
}

/** "You paid Rita", "Rita paid you", "Pedro paid Rita": a payment's title in the list and detail. */
export function paymentTitle(
  payment: Settlement,
  names: ReturnType<typeof memberNames>,
  me: string | undefined,
  t: TFunction,
) {
  return payment.from === me
    ? t('groupExpenses.payment.youPaid', { to: names.name(payment.to) })
    : payment.to === me
      ? t('groupExpenses.payment.paidYou', { from: names.name(payment.from) })
      : t('groupExpenses.payment.paid', {
          from: names.name(payment.from),
          to: names.name(payment.to),
        })
}
