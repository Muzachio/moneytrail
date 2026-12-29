import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from './client'
import { useMoneyMutation } from './moneyMutation'
import { dataOrThrow } from './problem'
import type { components } from './schema'
import { useRefetchAfterMoneyMoved } from './transactions'

export type StatementImport = components['schemas']['StatementImport']
export type ImportedFile = components['schemas']['ImportedFile']
export type ImportMapping = components['schemas']['ImportMapping']
export type ImportDateFormat = components['schemas']['ImportDateFormat']
export type ImportDecimalSeparator =
  components['schemas']['ImportDecimalSeparator']
export type ImportSign = components['schemas']['ImportSign']
export type ImportRow = components['schemas']['ImportRow']
export type ImportChoice = components['schemas']['ImportChoice']

export function importKey(id: string) {
  return ['imports', id] as const
}

/** How often an import being recorded is asked about, in milliseconds: it takes seconds. */
const RECORDING_POLL = 1000

/**
 * An import, asked for again while its rows are being recorded. Once they are, the money lists are
 * fetched again too.
 */
export function useImport(id: string) {
  const queryClient = useQueryClient()
  const refetchMoney = useRefetchAfterMoneyMoved()
  return useQuery({
    queryKey: importKey(id),
    queryFn: async () => {
      const found = dataOrThrow(
        await api.GET('/v1/imports/{id}', { params: { path: { id } } }),
      )
      const before = queryClient.getQueryData<StatementImport>(importKey(id))
      if (before?.status === 'RECORDING' && found.status === 'RECORDED') {
        void refetchMoney()
      }
      return found
    },
    refetchInterval: ({ state }) =>
      state.data?.status === 'RECORDING' ? RECORDING_POLL : false,
  })
}

/**
 * Uploads a statement into an account (`POST /v1/imports`), which records nothing yet. Only the
 * file's bytes are sent: its name often holds the account holder's (ADR-0021).
 */
export function useUploadStatement() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async ({
      accountId,
      file,
    }: {
      accountId: string
      file: File
    }) =>
      dataOrThrow(
        await api.POST('/v1/imports', {
          params: { query: { accountId } },
          headers: { 'Content-Type': 'text/csv' },
          // The generated type of a binary body is `string`; the file goes as it is, never decoded.
          body: file as unknown as string,
          bodySerializer: (body) => body,
        }),
      ),
    onSuccess: (uploaded) =>
      queryClient.setQueryData(importKey(uploaded.id), uploaded),
  })
}

/**
 * Says what the columns hold (`PUT /v1/imports/{id}/mapping`) and answers every row as it will be
 * read. The person changes one column after another, so the requests go one at a time: the last
 * change is then the one the API keeps, and the one on the page.
 */
export function useMapImport(id: string) {
  const queryClient = useQueryClient()
  return useMutation({
    scope: { id: `import-mapping-${id}` },
    mutationFn: async (mapping: ImportMapping) =>
      dataOrThrow(
        await api.PUT('/v1/imports/{id}/mapping', {
          params: { path: { id } },
          body: mapping,
        }),
      ),
    onSuccess: (mapped) => queryClient.setQueryData(importKey(id), mapped),
  })
}

/** Confirms the rows to record (`POST /v1/imports/{id}/confirm`); `useImport` then follows them. */
export function useConfirmImport(id: string) {
  const queryClient = useQueryClient()
  return useMoneyMutation({
    mutationFn: async (rows: ImportChoice[], key: string) =>
      dataOrThrow(
        await api.POST('/v1/imports/{id}/confirm', {
          params: { path: { id }, header: { 'Idempotency-Key': key } },
          body: { rows },
        }),
      ),
    onSuccess: (recording) =>
      queryClient.setQueryData(importKey(id), recording),
    // The answer may have been lost, or the import confirmed on another device: the page shows
    // where it stands now.
    onError: () => queryClient.invalidateQueries({ queryKey: importKey(id) }),
  })
}

/** Deletes an import nobody confirmed, and its file with it (`DELETE /v1/imports/{id}`). */
export function useDiscardImport(id: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async () => {
      const { error, response } = await api.DELETE('/v1/imports/{id}', {
        params: { path: { id } },
      })
      // Discarded already, or deleted after its 7 days: either way the file is gone.
      if (!response.ok && response.status !== 404) {
        dataOrThrow({ error, response })
      }
    },
    onSuccess: () => queryClient.removeQueries({ queryKey: importKey(id) }),
    onError: () => queryClient.invalidateQueries({ queryKey: importKey(id) }),
  })
}
