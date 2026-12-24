import {
  keepPreviousData,
  useInfiniteQuery,
  useQuery,
  useQueryClient,
} from '@tanstack/react-query'
import { accountsKey } from './accounts'
import { api } from './client'
import { useMoneyMutation } from './moneyMutation'
import { dataOrThrow } from './problem'
import { reportsKey } from './reports'
import type { components } from './schema'
import { addMonths, type Day, type Month } from '@/lib/dates'
import { firstLines } from '@/lib/exports'

export type Transaction = components['schemas']['Transaction']
export type TransactionGroupLink = components['schemas']['TransactionGroupLink']
export type TransactionType = components['schemas']['TransactionType']
export type NewTransaction = components['schemas']['NewTransaction']
export type TransactionDetail = components['schemas']['TransactionDetail']
export type TransactionPage = components['schemas']['TransactionPage']
export type MonthSummary = components['schemas']['MonthSummary']
export type Posting = components['schemas']['Posting']
export type TrailStep = components['schemas']['TrailStep']

/** What the transactions page shows: a month, and the filters that narrow it. */
export type TransactionFilters = {
  month: string
  type?: TransactionType
  accountId?: string
  categoryId?: string
  q?: string
}

/** Lists and details alike: anything that moves money changes both. */
export const transactionsKey = ['transactions'] as const

export function transactionKey(id: string) {
  return [...transactionsKey, 'detail', id] as const
}

/** The API's default page size: most months fit in one page, and Load more fetches the rest. */
export const PAGE_SIZE = 50

/**
 * A month's transactions for `filters`, newest first, a page at a time, with the month's totals.
 *
 * While another month or filter loads, the previous list stays on screen, dimmed by the page,
 * rather than giving way to "Loading" at every letter typed in the search.
 */
export function useTransactions(filters: TransactionFilters) {
  return useInfiniteQuery({
    queryKey: [...transactionsKey, 'list', filters],
    queryFn: async ({ pageParam }) =>
      dataOrThrow(
        await api.GET('/v1/transactions', {
          params: {
            query: { ...filters, cursor: pageParam, limit: PAGE_SIZE },
          },
        }),
      ),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (page) => page.nextCursor,
    placeholderData: keepPreviousData,
  })
}

/** The API's largest page: what `useCategoryUse` counts of each month. */
const LARGEST_PAGE = 100

/** An hour, in milliseconds: which categories are used most changes slowly. */
const CATEGORY_USE_STALE_TIME = 60 * 60 * 1000

/**
 * How many transactions each category has in `month` and the month before, by category id, counting
 * the newest of each month up to a page.
 *
 * It only puts the most used categories first, so nothing waits for it: outside `transactionsKey`,
 * saving a transaction does not fetch it again.
 */
export function useCategoryUse(month: Month) {
  return useQuery({
    queryKey: ['category-use', month],
    queryFn: async () => {
      const pages = await Promise.all(
        [month, addMonths(month, -1)].map(async (counted) =>
          dataOrThrow(
            await api.GET('/v1/transactions', {
              params: { query: { month: counted, limit: LARGEST_PAGE } },
            }),
          ),
        ),
      )
      const use: Record<string, number> = {}
      for (const { categoryId } of pages.flatMap((page) => page.items)) {
        if (categoryId !== undefined) {
          use[categoryId] = (use[categoryId] ?? 0) + 1
        }
      }
      return use
    },
    staleTime: CATEGORY_USE_STALE_TIME,
  })
}

/** A transaction with its ledger postings and its trail of reversals and corrections. */
export function useTransaction(id: string) {
  return useQuery({
    queryKey: transactionKey(id),
    queryFn: async () =>
      dataOrThrow(
        await api.GET('/v1/transactions/{id}', { params: { path: { id } } }),
      ),
  })
}

/** A language of the app, which the CSV export writes its format and its names in. */
export type ExportLanguage = components['schemas']['Language']

/** What the CSV export writes: the days from `from` to `to`, of all accounts or of one. */
export type ExportQuery = {
  from: Day
  to: Day
  accountId?: string
  language: ExportLanguage
}

/** The export's file as the API sent it, and the lines the dialog shows of it. */
export type TransactionsFile = { file: Blob; firstLines: string[] }

/** The column names and four rows, as in the design canvas. */
const PREVIEW_LINES = 5

/**
 * The CSV export of `query` (`GET /v1/transactions/export`), fetched once: the dialog shows its
 * first lines and downloads the same bytes, the byte order mark included. Under `transactionsKey`,
 * so a transaction recorded meanwhile makes it fetch again.
 */
export function useTransactionsExport(
  query: ExportQuery,
  { enabled = true } = {},
) {
  return useQuery({
    queryKey: [...transactionsKey, 'export', query],
    queryFn: async (): Promise<TransactionsFile> => {
      const file = dataOrThrow(
        await api.GET('/v1/transactions/export', {
          params: { query },
          parseAs: 'blob',
        }),
      )
      return { file, firstLines: firstLines(await file.text(), PREVIEW_LINES) }
    },
    enabled,
  })
}

/**
 * After money moved: the transactions (lists, totals, trails), the accounts (balances, this
 * month's change) and the reports (the summary) are fetched again. Waited for, so the list is up
 * to date when a dialog closes.
 */
export function useRefetchAfterMoneyMoved() {
  const queryClient = useQueryClient()
  return () =>
    Promise.all([
      queryClient.invalidateQueries({ queryKey: transactionsKey }),
      queryClient.invalidateQueries({ queryKey: accountsKey }),
      queryClient.invalidateQueries({ queryKey: reportsKey }),
    ])
}

/**
 * Records an expense, an income or a transfer, with `idempotencyKey` on every attempt: the dialog
 * keeps one key while it is open, so a double tap or a retry records the transaction once.
 */
export function useCreateTransaction(idempotencyKey: string) {
  const refetch = useRefetchAfterMoneyMoved()
  return useMoneyMutation({
    idempotencyKey,
    mutationFn: async (transaction: NewTransaction, key: string) =>
      dataOrThrow(
        await api.POST('/v1/transactions', {
          params: { header: { 'Idempotency-Key': key } },
          body: transaction,
        }),
      ),
    onSuccess: refetch,
  })
}

/**
 * Moves what a share of a group took from, or brought to, one of the person's accounts onto
 * another (`POST /v1/transactions/{id}/account`): the only change of such a transaction made here,
 * the rest is made in the group. Answers the corrected transaction's detail.
 */
export function useChangeTransactionAccount(idempotencyKey: string) {
  const queryClient = useQueryClient()
  const refetch = useRefetchAfterMoneyMoved()
  return useMoneyMutation({
    idempotencyKey,
    mutationFn: async (
      { id, accountId }: { id: string; accountId: string },
      key: string,
    ) =>
      dataOrThrow(
        await api.POST('/v1/transactions/{id}/account', {
          params: { path: { id }, header: { 'Idempotency-Key': key } },
          body: { accountId },
        }),
      ),
    onSuccess: async (detail) => {
      queryClient.setQueryData(transactionKey(detail.transaction.id), detail)
      await refetch()
    },
  })
}

/**
 * Reverses a transaction, or edits it: with a `replacement`, the API reverses it and records the
 * correction in one request, so an edit can never stop halfway with the transaction gone.
 *
 * Answers the correction's detail after an edit, the reversed transaction's otherwise.
 */
export function useReverseTransaction(idempotencyKey: string) {
  const queryClient = useQueryClient()
  const refetch = useRefetchAfterMoneyMoved()
  return useMoneyMutation({
    idempotencyKey,
    mutationFn: async (
      { id, replacement }: { id: string; replacement?: NewTransaction },
      key: string,
    ) =>
      dataOrThrow(
        await api.POST('/v1/transactions/{id}/reverse', {
          params: { path: { id }, header: { 'Idempotency-Key': key } },
          body: replacement === undefined ? {} : { replacement },
        }),
      ),
    onSuccess: async (detail) => {
      queryClient.setQueryData(transactionKey(detail.transaction.id), detail)
      await refetch()
    },
  })
}
