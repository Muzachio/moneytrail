import type {
  NewRecurringRule,
  RecurringRule,
  RecurringRuleUpdate,
} from '@/api/recurring'
import type { NewTransaction } from '@/api/transactions'
import { addDays, apiToday, type Day } from '@/lib/dates'
import {
  earliestStart,
  firstOnOrAfter,
  occurrencesBetween,
  scheduleOf,
} from '@/lib/recurring'
import { type fakeTransactions, Refused } from './fakeTransactions'

/**
 * A rule as the fake keeps it, as the API's table does: the day of its next occurrence, whatever
 * its state, and when and why it was paused if it is. The API says the rest from them.
 */
export type TestRule = Omit<
  RecurringRule,
  'status' | 'nextOn' | 'pausedAt' | 'pausedBecause'
> & { nextOn: Day; pause?: { at: string; reason?: string } }

const ruleIds = [
  'categoryId',
  'accountId',
  'fromAccountId',
  'toAccountId',
] as const

/** What the rule records on `day`. */
function transactionOn(
  rule: Pick<
    TestRule,
    'type' | 'amount' | 'description' | (typeof ruleIds)[number]
  >,
  day: Day,
): NewTransaction {
  const transaction: NewTransaction = {
    type: rule.type,
    amount: rule.amount,
    description: rule.description,
    occurredOn: day,
  }
  for (const id of ruleIds) {
    if (rule[id] !== undefined) {
      transaction[id] = rule[id]
    }
  }
  return transaction
}

/**
 * The recurring rules of the in-memory API (#141), with the rules of the real one that the pages
 * rely on: a rule records, through the ledger and with itself as the origin, every occurrence due
 * by today when it is made or starts recording again; a resumed rule skips the days it was paused;
 * an end is today at the earliest; and a rule is checked as its transaction would be.
 */
export function fakeRecurring(
  ledger: ReturnType<typeof fakeTransactions>,
  seed: TestRule[],
  newId: () => string,
) {
  const rules = seed.map((rule) => ({ ...rule }))

  const status = (rule: TestRule): RecurringRule['status'] => {
    if (rule.pause !== undefined) {
      return 'PAUSED'
    }
    return rule.endsOn === undefined || rule.nextOn <= rule.endsOn
      ? 'ACTIVE'
      : 'ENDED'
  }

  const toApi = (rule: TestRule): RecurringRule => {
    const { nextOn, pause, ...rest } = rule
    const state = status(rule)
    return {
      ...rest,
      status: state,
      ...(state === 'ACTIVE' && { nextOn }),
      ...(pause !== undefined && {
        pausedAt: pause.at,
        ...(pause.reason !== undefined && { pausedBecause: pause.reason }),
      }),
    }
  }

  const find = (id: string) => {
    const rule = rules.find((found) => found.id === id)
    if (rule === undefined) {
      throw new Refused(404, 'recurring_rule_not_found')
    }
    return rule
  }

  function recordDue(rule: TestRule, today: Day) {
    if (status(rule) !== 'ACTIVE') {
      return
    }
    const schedule = scheduleOf(rule)
    const days = occurrencesBetween(schedule, rule.nextOn, today)
    for (const day of days) {
      ledger.record(transactionOn(rule, day), {
        kind: 'RECURRING_RULE',
        sourceId: rule.id,
      })
    }
    const latest = days.at(-1)
    if (latest !== undefined) {
      rule.nextOn = firstOnOrAfter(schedule, addDays(latest, 1))
    }
  }

  function create(body: NewRecurringRule): RecurringRule {
    const today = apiToday()
    if (
      body.startsOn < earliestStart(today) ||
      (body.endsOn !== undefined && body.endsOn < body.startsOn)
    ) {
      throw new Refused(400, 'invalid_period')
    }
    const rule: TestRule = {
      id: newId(),
      type: body.type,
      amount: body.amount,
      description: body.description.trim(),
      frequency: body.frequency,
      startsOn: body.startsOn,
      ...(body.endsOn !== undefined && { endsOn: body.endsOn }),
      createdAt: new Date().toISOString(),
      nextOn: body.startsOn,
    }
    for (const id of ruleIds) {
      if (body[id] !== undefined) {
        rule[id] = body[id]
      }
    }
    ledger.check(transactionOn(rule, rule.startsOn))
    rules.push(rule)
    recordDue(rule, today)
    return toApi(rule)
  }

  function update(id: string, change: RecurringRuleUpdate): RecurringRule {
    const rule = find(id)
    const today = apiToday()
    if (
      Object.keys(change).length === 0 ||
      (change.endsOn !== undefined && change.noEnd === true)
    ) {
      throw new Refused(400, 'bad_request')
    }
    if (
      change.endsOn !== undefined &&
      (change.endsOn < today || change.endsOn < rule.startsOn)
    ) {
      throw new Refused(400, 'invalid_period')
    }
    const changed: TestRule = { ...rule }
    if (change.amount !== undefined) {
      changed.amount = change.amount
    }
    if (change.description !== undefined) {
      changed.description = change.description.trim()
    }
    for (const field of ruleIds) {
      if (change[field] !== undefined) {
        changed[field] = change[field]
      }
    }
    if (change.endsOn !== undefined) {
      changed.endsOn = change.endsOn
    } else if (change.noEnd === true) {
      delete changed.endsOn
    }
    if (change.paused === true && rule.pause === undefined) {
      changed.pause = { at: new Date().toISOString() }
    } else if (change.paused === false) {
      delete changed.pause
    }
    // Starting again skips the days it did not record on.
    if (status(rule) !== 'ACTIVE' && changed.pause === undefined) {
      const fromToday = firstOnOrAfter(scheduleOf(changed), today)
      if (fromToday > changed.nextOn) {
        changed.nextOn = fromToday
      }
    }
    if (status(changed) === 'ACTIVE') {
      ledger.check(transactionOn(changed, changed.nextOn))
    }
    for (const key of Object.keys(rule) as (keyof TestRule)[]) {
      delete rule[key]
    }
    Object.assign(rule, changed)
    recordDue(rule, today)
    return toApi(rule)
  }

  return {
    rules,
    list: () => ({ items: rules.map(toApi) }),
    get: (id: string) => toApi(find(id)),
    create,
    update,
  }
}
