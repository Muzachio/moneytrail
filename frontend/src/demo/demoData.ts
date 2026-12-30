import type { StatementImport } from '@/api/imports'
import type { Receipt } from '@/api/invoices'
import type { Transaction } from '@/api/transactions'
import type { Language } from '@/i18n/language'
import { addDays, addMonths, type Day, monthOf } from '@/lib/dates'
import { firstOnOrAfter, occurrencesBetween, scheduleOf } from '@/lib/recurring'
import {
  sharesOf,
  type TestExpense,
  testExpense,
  type TestSettlement,
  testSettlement,
} from './api/fakeGroupExpenses'
import { testGroup, testMember } from './api/fakeGroups'
import type { TestRule } from './api/fakeRecurring'
import { activityOf } from './api/fakeSettlements'
import {
  defaultCategories,
  euros,
  inMemoryApi,
  testAccount,
  testId,
  testTransaction,
  testUser,
} from './api/inMemoryApi'
import { demoTexts } from './demoTexts'

/** The same group whenever the demo starts over, so that its page stays open. */
const GROUP_ID = '00000000-0000-4000-9000-000000000001'

/** The Portuguese tax ID that stands for nobody: the shop is invented, so it cannot have a real one. */
const SHOP_TAX_ID = '999999990'

/** What the groceries and the like cost more or less in each of the six months, oldest first. */
const variation = [-340, 210, 480, -125, 60, 0]

/** What a transaction was for and between which accounts, before it has a day. */
type Sketch = Omit<Partial<Transaction>, 'amount' | 'description'> &
  Pick<Transaction, 'description'> & { cents: number }

/**
 * The in-memory API with the demo's data: Ana Teste's last six months up to `today` and a weekend
 * away with two friends, one of whom she still owes. Everything is invented. The 1st of a month has its
 * salary and rent, so the Summary always has something to show.
 */
export function demoApi(language: Language, today: Day) {
  const text = demoTexts[language]
  const categories = defaultCategories()
  const category = (key: string) =>
    categories.find((category) => category.key === key)!.id

  // The balances of the day before the first of the six months.
  const checking = testAccount({ name: text.checking, balance: euros(84000) })
  const emergency = testAccount({
    name: text.emergency,
    type: 'SAVINGS',
    balance: euros(300000),
  })
  const fund = testAccount({
    name: text.fund,
    type: 'INVESTMENT',
    balance: euros(60000),
  })
  const wallet = testAccount({
    name: text.wallet,
    type: 'CASH',
    balance: euros(2500),
  })
  const card = testAccount({
    name: text.card,
    type: 'CREDIT_CARD',
    balance: euros(-12400),
  })

  const spent = (
    description: string,
    key: string,
    accountId: string,
    cents: number,
  ): Sketch => ({
    type: 'EXPENSE',
    description,
    categoryId: category(key),
    accountId,
    cents,
  })
  const received = (
    description: string,
    key: string,
    cents: number,
  ): Sketch => ({
    ...spent(description, key, checking.id, cents),
    type: 'INCOME',
  })
  const moved = (
    description: string,
    toAccountId: string,
    cents: number,
  ): Sketch => ({
    type: 'TRANSFER',
    description,
    fromAccountId: checking.id,
    toAccountId,
    cents,
  })

  const thisMonth = monthOf(today)
  const months = variation.map((_, index) =>
    addMonths(thisMonth, index + 1 - variation.length),
  )
  const history: (Sketch & { day: Day })[] = []

  const rule = (
    { cents, ...sketch }: Sketch,
    startsOn: Day,
    frequency: TestRule['frequency'] = 'MONTHLY',
  ): TestRule => {
    const schedule = scheduleOf({ frequency, startsOn })
    const id = testId()
    for (const day of occurrencesBetween(schedule, startsOn, today)) {
      const origin = { kind: 'RECURRING_RULE' as const, sourceId: id }
      history.push({ ...sketch, cents, day, origin })
    }
    return {
      type: 'EXPENSE',
      ...sketch,
      id,
      amount: euros(cents),
      frequency,
      startsOn,
      nextOn: firstOnOrAfter(schedule, addDays(today, 1)),
      createdAt: recorded(startsOn),
    }
  }
  const recurringRules = [
    rule(received(text.salary, 'salary', 185000), `${months[0]}-01`),
    rule(spent(text.rent, 'housing', checking.id, 65000), `${months[0]}-01`),
    rule(moved(text.savings, emergency.id, 25000), `${months[0]}-02`),
    rule(moved(text.investment, fund.id, 10000), `${months[0]}-02`),
    rule(spent(text.streaming, 'leisure', card.id, 1399), `${months[0]}-12`),
    rule(
      spent(text.carInsurance, 'transport', checking.id, 31240),
      `${months[2]}-14`,
      'YEARLY',
    ),
  ]

  // Last month's statement of the main account was imported on the 1st of this one.
  const importId = testId()
  const lastMonth = months.length - 2
  let imported = 0

  months.forEach((month, index) => {
    const groceries = (cents: number) =>
      spent(text.groceries, 'food', checking.id, cents + variation[index])
    const entries: [day: string, Sketch][] = [
      ['03', spent(text.pass, 'transport', checking.id, 4000)],
      ['04', groceries(4735)],
      ['05', moved(text.cardPayment, card.id, 12500)],
      ['06', spent(text.lunch, 'food', wallet.id, 980)],
      ['08', spent(text.phone, 'bills', checking.id, 3490)],
      ['09', moved(text.cash, wallet.id, 3000)],
      ['11', groceries(3980)],
      ['14', spent(text.dinner, 'food', card.id, 2750 + variation[index])],
      ['17', spent(text.pharmacy, 'health', card.id, 1285)],
      ['18', groceries(5210)],
      ['19', spent(text.lunch, 'food', wallet.id, 1050)],
      ['20', spent(text.coffee, 'food', wallet.id, 640)],
      [
        '22',
        spent(text.electricity, 'bills', checking.id, 4120 - variation[index]),
      ],
      ['23', spent(text.cinema, 'leisure', card.id, 1500)],
      ['25', groceries(4390)],
      ['27', spent(text.clothes, 'shopping', card.id, 5490)],
    ]
    for (const [day, sketch] of entries) {
      const { accountId, fromAccountId } = sketch
      const fromStatement =
        index === lastMonth && [accountId, fromAccountId].includes(checking.id)
      if (fromStatement) {
        imported++
      }
      history.push({
        ...sketch,
        day: `${month}-${day}`,
        ...(fromStatement && {
          origin: { kind: 'IMPORT', sourceId: importId },
        }),
      })
    }
  })
  history.push(
    {
      ...spent(text.train, 'transport', card.id, 3120),
      day: `${months[2]}-24`,
    },
    { ...received(text.refund, 'refunds', 2499), day: `${months[3]}-19` },
    { ...received(text.gift, 'gifts', 5000), day: `${months[4]}-16` },
  )

  const receiptId = testId()
  const receiptDay = addDays(today, -1)
  history.push({
    ...spent('Mercearia Ribeiro', 'food', checking.id, 3872),
    day: receiptDay,
    origin: { kind: 'RECEIPT', sourceId: receiptId },
  })

  // Oldest first: the ids grow with it, as the API's do, and order each day.
  const transactions = history
    .filter(({ day }) => day <= today)
    .sort((a, b) => a.day.localeCompare(b.day))
    .map(({ day, cents, ...sketch }) =>
      testTransaction({
        ...sketch,
        amount: euros(cents),
        occurredOn: day,
        recordedAt: recorded(day),
      }),
    )
  const receipt: Receipt = {
    id: receiptId,
    transactionId: transactions.find(
      ({ origin }) => origin?.sourceId === receiptId,
    )!.id,
    merchantTaxId: SHOP_TAX_ID,
    documentType: 'FS',
    documentId: 'FS 1A/4821',
    atcud: 'JJ37MBKV-4821',
    issuedOn: receiptDay,
    tax: euros(312),
    total: euros(3872),
    recordedAt: recorded(receiptDay),
  }
  const statement: StatementImport = {
    id: importId,
    accountId: checking.id,
    status: 'RECORDED',
    // Left out: what the recurring rules had recorded, and the birthday gift added by hand.
    report: {
      recorded: imported,
      importedBefore: 0,
      leftOut: 5,
      unreadable: 0,
    },
    createdAt: recorded(`${thisMonth}-01`),
  }

  const memory = inMemoryApi({
    accounts: [checking, emergency, fund, wallet, card],
    categories,
    transactions,
    receipts: [receipt],
    imports: [statement],
    merchants: {
      [SHOP_TAX_ID]: {
        name: 'Mercearia Ribeiro',
        categoryId: category('food'),
      },
    },
    recurringRules,
    // Late in the month: one close to its limit, one at 80% of it and one over.
    budgets: (
      [
        ['food', 30000],
        ['transport', 5000],
        ['leisure', 2500],
      ] as const
    ).map(([key, cents]) => ({
      categoryId: category(key),
      month: months[0],
      limit: euros(cents),
    })),
    ...weekendInPorto(text, today),
  })
  // The accounts were given their first balances: what the six months moved comes on top.
  for (const transaction of memory.transactions) {
    memory.ledger.move(transaction, 1)
  }
  return memory
}

/** A group with two invented friends, where Ana owes one of them after the other paid up. */
function weekendInPorto(text: (typeof demoTexts)[Language], today: Day) {
  const ago = (days: number) => addDays(today, -days)
  const joinedAt = recorded(ago(14))
  const [ana, rita, joao] = [
    { ...testMember({ name: testUser.name, joinedAt }), userId: testUser.id },
    testMember({ name: 'Rita', userId: testId(), joinedAt }),
    testMember({ name: 'João', userId: testId(), joinedAt }),
  ]
  const members = [ana, rita, joao]
  const paid = (
    by: typeof ana,
    amount: number,
    description: string,
    category: TestExpense['category'],
    day: Day,
  ) =>
    testExpense(GROUP_ID, {
      id: testId(),
      amount,
      description,
      category,
      paidBy: by.userId,
      members,
      occurredOn: day,
      recordedAt: recorded(day),
    })
  const groupExpenses = [
    paid(joao, 9000, text.trainForAll, 'transport', ago(10)),
    paid(rita, 18000, text.apartment, 'travel', ago(9)),
    paid(ana, 7260, text.groupDinner, 'restaurants', ago(8)),
    paid(ana, 2415, text.breakfast, 'groceries', ago(7)),
  ]
  const settlements = [
    testSettlement(GROUP_ID, {
      id: testId(),
      from: joao.userId,
      to: rita.userId,
      amount: 3225,
      occurredOn: ago(3),
      recordedAt: recorded(ago(3)),
    }),
  ]
  const entries: (TestExpense | TestSettlement)[] = [
    ...groupExpenses,
    ...settlements,
  ]
  return {
    groups: [
      testGroup({
        id: GROUP_ID,
        name: text.group,
        members,
        createdAt: joinedAt,
        myBalance: euros(
          entries.reduce((sum, entry) => {
            const { paid, share } = sharesOf(entry, ana.userId)
            return sum + paid - share
          }, 0),
        ),
      }),
    ],
    groupExpenses,
    settlements,
    activity: [
      {
        id: testId(),
        groupId: GROUP_ID,
        kind: 'GROUP_CREATED' as const,
        actorId: ana.userId,
        occurredAt: joinedAt,
        groupName: text.group,
      },
      ...entries.map((entry) => ({
        ...activityOf(GROUP_ID, entry.recordedBy, {
          type: 'split' in entry ? 'EXPENSE' : 'SETTLEMENT',
          recorded: entry,
        }),
        id: testId(),
        occurredAt: entry.recordedAt,
      })),
    ],
  }
}

/** When something of `day` was recorded: that morning, or now if the day has not got that far. */
function recorded(day: Day) {
  const now = new Date().toISOString()
  const morning = `${day}T09:30:00.000Z`
  return morning < now ? morning : now
}
