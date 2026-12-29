import type { Account } from '@/api/accounts'
import type { Category } from '@/api/categories'
import type { GroupMirror, GroupMirrorSettings } from '@/api/groupMirror'
import type { Transaction } from '@/api/transactions'
import { type GroupChange, sharesOf } from './fakeGroupExpenses'
import type { TestGroup } from './fakeGroups'
import type { fakeTransactions } from './fakeTransactions'

/**
 * "Record in my accounts" (#94, ADR-0015): while it is on for a group, each expense and payment the
 * person takes part in is recorded in their transactions too, with the group's account holding what
 * the others owe them. That account's balance is always the person's balance in the group.
 */
export function fakeMirrors(
  ledger: ReturnType<typeof fakeTransactions>,
  accounts: Account[],
  categories: Category[],
  newAccount: (overrides: Pick<Account, 'name'> & Partial<Account>) => Account,
  me: string | undefined,
) {
  const mirrors = new Map<string, GroupMirror>()
  const accountOf = (groupId: string) =>
    accounts.find((account) => account.groupId === groupId)

  function turnOn(
    group: TestGroup,
    { categoryId, accountId }: GroupMirrorSettings,
  ): GroupMirror {
    let account = accountOf(group.id)
    if (account === undefined) {
      account = newAccount({
        name: group.name,
        type: 'GROUP',
        groupId: group.id,
      })
      accounts.push(account)
    }
    Object.assign(account, {
      archived: false,
      archivedAt: undefined,
      balance: { ...group.myBalance },
    })
    const mirror = {
      enabled: true,
      categoryId,
      accountId,
      groupAccountId: account.id,
    }
    mirrors.set(group.id, mirror)
    return mirror
  }

  function turnOff(groupId: string): GroupMirror {
    const account = accountOf(groupId)
    if (account !== undefined && mirrors.get(groupId)?.enabled) {
      Object.assign(account, {
        archived: true,
        archivedAt: new Date().toISOString(),
        balance: { ...account.balance, amountMinor: 0 },
      })
    }
    const mirror = { enabled: false }
    mirrors.set(groupId, mirror)
    return mirror
  }

  /** What an entry of the group is in the person's own transactions, when they take part in it. */
  function transactionOf(
    group: TestGroup,
    { type, recorded: entry }: GroupChange,
    { categoryId, groupAccountId }: GroupMirror,
    paymentAccountId: string,
  ) {
    if (entry === undefined) {
      return undefined
    }
    const { paid, share } = sharesOf(entry, me)
    if (paid === 0 && share === 0) {
      return undefined
    }
    const money = (amountMinor: number) => ({
      amountMinor,
      currency: group.currency,
    })
    const link = {
      groupId: group.id,
      groupAccountId: groupAccountId!,
      groupEntryId: entry.id,
      type,
    }
    if ('split' in entry && share > 0) {
      return {
        type: 'EXPENSE' as const,
        amount: money(share),
        occurredOn: entry.occurredOn,
        description: entry.description,
        categoryId:
          categories.find(
            ({ key, kind, archived }) =>
              kind === 'EXPENSE' && !archived && key === entry.category,
          )?.id ?? categoryId,
        accountId: paid > 0 ? paymentAccountId : groupAccountId,
        group: { ...link, ...(paid > 0 && { paid: money(paid) }) },
      }
    }
    // Paid for the others only, or a payment between members: it moves, and nobody spends it.
    const [fromAccountId, toAccountId] =
      paid > 0
        ? [paymentAccountId, groupAccountId]
        : [groupAccountId, paymentAccountId]
    return {
      type: 'TRANSFER' as const,
      amount: money(paid > 0 ? paid : share),
      occurredOn: entry.occurredOn,
      description: 'split' in entry ? entry.description : group.name,
      fromAccountId,
      toAccountId,
      group: link,
    }
  }

  /** Follows a change in the group: records the person's part, corrects it or reverses it. */
  function follow(group: TestGroup, change: GroupChange) {
    const mirror = mirrors.get(group.id)
    if (!mirror?.enabled) {
      return
    }
    const { reversed } = change
    const before =
      reversed &&
      ledger
        .inEffect()
        .find((transaction) => transaction.group?.groupEntryId === reversed.id)
    // A correction keeps the account the person chose for it.
    const paymentAccountId =
      (before && ownAccountOf(before)) ?? mirror.accountId!
    const now = transactionOf(group, change, mirror, paymentAccountId)
    if (before !== undefined) {
      ledger.correct(before.id, now)
    } else if (now !== undefined && !tookPart(reversed)) {
      ledger.post(now)
    }
    // An entry from before the mirror was on never becomes a transaction: it only moves the balance.
    accountOf(group.id)!.balance = { ...group.myBalance }
  }

  function tookPart(entry: GroupChange['reversed']) {
    if (entry === undefined) {
      return false
    }
    const { paid, share } = sharesOf(entry, me)
    return paid > 0 || share > 0
  }

  return { mirrors, turnOn, turnOff, follow }
}

/** The person's own account in a share of a group, or none when somebody else paid for it. */
function ownAccountOf({
  group,
  accountId,
  fromAccountId,
  toAccountId,
}: Transaction) {
  return [accountId, fromAccountId, toAccountId].find(
    (id) => id !== undefined && id !== group?.groupAccountId,
  )
}
