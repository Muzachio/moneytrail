import type { Account } from '@/api/accounts'
import type { Category } from '@/api/categories'
import type {
  ImportChoice,
  ImportMapping,
  ImportRow,
  StatementImport,
} from '@/api/imports'
import type { NewTransaction, Transaction } from '@/api/transactions'
import { i18n } from '@/i18n/i18n'
import { addDays } from '@/lib/dates'
import { type fakeTransactions, Refused } from './fakeTransactions'
import {
  completeMapping,
  type ReadRow,
  readRows,
  readStatement,
  type Statement,
} from './statementReader'

type ReadableRow = Exclude<ReadRow, { problem: unknown }>

/** An import as the fake keeps it: what the API answers without the file, and the file while it has it. */
type KeptImport = Pick<
  StatementImport,
  'id' | 'accountId' | 'status' | 'createdAt' | 'report' | 'choices' | 'failure'
> & { statement?: Statement; mapping?: ImportMapping }

/**
 * The statement imports of the in-memory API (#147), with the rules of the real one that the pages
 * rely on: an account remembers the mapping of a file with the same column names and the rows it
 * already imported, a row like a transaction in the account says so, a category is suggested from
 * the file or from the last one chosen for the same description, and everything confirmed is
 * recorded or nothing is.
 */
export function fakeImports(
  ledger: ReturnType<typeof fakeTransactions>,
  accounts: Account[],
  categories: Category[],
  seed: StatementImport[],
  newId: () => string,
) {
  const imports: KeptImport[] = seed.map((found) => ({ ...found }))
  const mappings = new Map<string, ImportMapping>()
  /** By account and row, the transaction each imported row was recorded as. */
  const importedRows = new Map<string, string>()
  const chosenCategories = new Map<string, string>()

  const find = (id: string) => {
    const found = imports.find((kept) => kept.id === id)
    if (found === undefined) {
      throw new Refused(404, 'import_not_found')
    }
    return found
  }

  /** An import nobody confirmed, with its file. */
  const findWaiting = (id: string) => {
    const found = find(id)
    if (found.statement === undefined) {
      throw new Refused(409, 'import_already_confirmed')
    }
    return { found, statement: found.statement }
  }

  const headerKey = (accountId: string, { file }: Statement) =>
    JSON.stringify([accountId, file.columns])

  /** Each row by what it says and its place among identical ones: two equal coffees are two. */
  function keysOf(accountId: string, rows: ReadableRow[]) {
    const seen = new Map<string, number>()
    return new Map(
      rows.map(({ line, occurredOn, cents, description }) => {
        const said = JSON.stringify([
          occurredOn,
          cents,
          comparable(description),
        ])
        const place = (seen.get(said) ?? 0) + 1
        seen.set(said, place)
        return [line, `${accountId} ${place} ${said}`]
      }),
    )
  }

  /** What a row looks like in the account: the same amount the same way, up to 3 days apart. */
  function lookalike(
    accountId: string,
    row: ReadableRow,
    fromThisFile: Set<string>,
  ): Transaction | undefined {
    const [from, to] = [addDays(row.occurredOn, -3), addDays(row.occurredOn, 3)]
    const apart = ({ occurredOn }: Transaction) =>
      Math.abs(Date.parse(occurredOn) - Date.parse(row.occurredOn))
    return ledger
      .inEffect()
      .filter(
        (transaction) =>
          !fromThisFile.has(transaction.id) &&
          transaction.occurredOn >= from &&
          transaction.occurredOn <= to &&
          ledger
            .postings(transaction)
            .some(
              (posting) =>
                posting.accountId === accountId &&
                posting.amount.amountMinor === row.cents,
            ),
      )
      .sort((a, b) => apart(a) - apart(b))
      .at(0)
  }

  function suggested(row: ReadableRow): string | undefined {
    const usable = categories.filter(
      ({ archived, kind }) => !archived && kind === typeOf(row),
    )
    const named = usable.find((category) =>
      namesOf(category).includes(comparable(row.category)),
    )
    const chosen = chosenCategories.get(comparable(row.description))
    return (named ?? usable.find(({ id }) => id === chosen))?.id
  }

  function review(
    accountId: string,
    statement: Statement,
    mapping: ImportMapping,
  ): ImportRow[] {
    const rows = readRows(statement, mapping)
    const keys = keysOf(accountId, rows.filter(isReadable))
    const fromThisFile = new Set(
      [...keys.values()].flatMap((key) => importedRows.get(key) ?? []),
    )
    return rows.map((row) => {
      if (!isReadable(row)) {
        return { line: row.line, state: 'UNREADABLE', problem: row.problem }
      }
      const { line, occurredOn, description, cents } = row
      const before = importedRows.has(keys.get(line)!)
      const like = before ? undefined : lookalike(accountId, row, fromThisFile)
      const categoryId = suggested(row)
      return {
        line,
        state: before
          ? 'IMPORTED_BEFORE'
          : like === undefined
            ? 'NEW'
            : 'LOOKS_RECORDED',
        occurredOn,
        description,
        type: typeOf(row),
        amount: { amountMinor: Math.abs(cents), currency: 'EUR' },
        ...(categoryId !== undefined && { categoryId }),
        ...(like !== undefined && {
          looksLike: {
            transactionId: like.id,
            occurredOn: like.occurredOn,
            description: like.description,
            ...(like.origin !== undefined && { originKind: like.origin.kind }),
          },
        }),
      }
    })
  }

  function toApi({
    statement,
    mapping,
    ...found
  }: KeptImport): StatementImport {
    return {
      ...found,
      ...(statement !== undefined && {
        file: statement.file,
        ...(mapping !== undefined && {
          mapping,
          rows: review(found.accountId, statement, mapping),
        }),
      }),
    }
  }

  function upload(accountId: string, bytes: Uint8Array): StatementImport {
    const account = accounts.find(({ id }) => id === accountId)
    if (account === undefined) {
      throw new Refused(422, 'account_not_found')
    }
    if (account.archived || account.type === 'GROUP') {
      throw new Refused(
        422,
        account.archived ? 'account_archived' : 'account_from_group',
      )
    }
    const statement = readStatement(bytes)
    const uploaded: KeptImport = {
      id: newId(),
      accountId,
      status: 'WAITING',
      createdAt: new Date().toISOString(),
      statement,
      mapping: mappings.get(headerKey(accountId, statement)),
    }
    imports.push(uploaded)
    return toApi(uploaded)
  }

  function map(id: string, mapping: ImportMapping): StatementImport {
    const { found, statement } = findWaiting(id)
    found.mapping = completeMapping(statement, mapping)
    // The choices were for the rows as the old mapping read them.
    found.status = 'WAITING'
    delete found.choices
    delete found.failure
    mappings.set(headerKey(found.accountId, statement), found.mapping)
    return toApi(found)
  }

  /**
   * Records at once what the API records in the background. Its answer still says `RECORDING`, as
   * the API's does; the next request finds how it went.
   */
  function confirm(id: string, choices: ImportChoice[]): StatementImport {
    const { found, statement } = findWaiting(id)
    const { accountId, mapping } = found
    if (mapping === undefined) {
      throw new Refused(422, 'import_not_mapped')
    }
    const read = readRows(statement, mapping).filter(isReadable)
    const keys = keysOf(accountId, read)
    const chosen = choices.map((choice) => {
      const row = read.find(({ line }) => line === choice.line)
      if (row === undefined) {
        throw new Refused(422, 'import_row_not_found')
      }
      return { choice, row, key: keys.get(row.line)! }
    })
    const recording: StatementImport = {
      id,
      accountId,
      status: 'RECORDING',
      createdAt: found.createdAt,
    }
    const wanted = chosen
      .filter(({ key }) => !importedRows.has(key))
      .sort((a, b) => a.row.occurredOn.localeCompare(b.row.occurredOn))
    for (const { choice, row } of wanted) {
      try {
        ledger.check(transactionOf(accountId, row, choice))
      } catch (error) {
        if (!(error instanceof Refused)) {
          throw error
        }
        found.status = 'FAILED'
        found.choices = choices
        found.failure = { line: row.line, code: error.code }
        return recording
      }
    }
    const rows = review(accountId, statement, mapping)
    const count = (state: ImportRow['state']) =>
      rows.filter((row) => row.state === state).length
    const report = {
      recorded: wanted.length,
      importedBefore: count('IMPORTED_BEFORE'),
      unreadable: count('UNREADABLE'),
    }
    for (const { choice, row, key } of wanted) {
      const recorded = ledger.record(transactionOf(accountId, row, choice), {
        kind: 'IMPORT',
        sourceId: id,
      })
      importedRows.set(key, recorded.id)
      if (choice.categoryId !== undefined) {
        chosenCategories.set(comparable(row.description), choice.categoryId)
      }
    }
    found.status = 'RECORDED'
    found.report = {
      ...report,
      leftOut:
        rows.length -
        report.recorded -
        report.importedBefore -
        report.unreadable,
    }
    delete found.statement
    delete found.choices
    delete found.failure
    return recording
  }

  function discard(id: string) {
    const { found } = findWaiting(id)
    imports.splice(imports.indexOf(found), 1)
  }

  return {
    imports,
    get: (id: string) => toApi(find(id)),
    upload,
    map,
    confirm,
    discard,
  }
}

function isReadable(row: ReadRow): row is ReadableRow {
  return !('problem' in row)
}

function typeOf({ cents }: ReadableRow) {
  return cents < 0 ? 'EXPENSE' : 'INCOME'
}

function transactionOf(
  accountId: string,
  row: ReadableRow,
  { categoryId, transferAccountId }: ImportChoice,
): NewTransaction {
  const common = {
    amount: { amountMinor: Math.abs(row.cents), currency: 'EUR' },
    occurredOn: row.occurredOn,
    description: row.description,
  }
  if (transferAccountId === undefined) {
    return { ...common, type: typeOf(row), categoryId, accountId }
  }
  const [fromAccountId, toAccountId] =
    row.cents < 0
      ? [accountId, transferAccountId]
      : [transferAccountId, accountId]
  return { ...common, type: 'TRANSFER', fromAccountId, toAccountId }
}

function comparable(text: string) {
  return text.trim().replace(/\s+/g, ' ').toLowerCase()
}

/** What a file may call a category: its typed name, or its known one in either language. */
function namesOf({ key, name }: Category) {
  return key === undefined
    ? [comparable(name ?? '')]
    : (['en', 'pt-PT'] as const).map((language) =>
        comparable(i18n.getFixedT(language)(`categories.names.${key}`)),
      )
}
