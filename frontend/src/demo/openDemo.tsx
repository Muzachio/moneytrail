import { QueryClientProvider } from '@tanstack/react-query'
import type { Middleware } from 'openapi-fetch'
import { createBrowserRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { api } from '@/api/client'
import { createQueryClient } from '@/api/queryClient'
import { i18n } from '@/i18n/i18n'
import { initialLanguage, isLanguage } from '@/i18n/language'
import { apiToday } from '@/lib/dates'
import { appRoute } from '@/routes'
import type { FakeAnswer } from './api/fakeGroups'
import type { Method, RequestInit } from './api/inMemoryApi'
import { demoApi } from './demoData'
import { DemoContext, demoPath } from './mode'

/**
 * The app on invented data (ADR-0023): its own pages under `/demo`, with every request answered in
 * memory. From here on this page load sends nothing to the API, so whoever opens the demo is not
 * signed in, or out, by it. `close` puts the network back, for the tests: the demo is left with a
 * full page navigation.
 */
export function openDemo() {
  const start = () => {
    const language = i18n.language
    return demoApi(
      isLanguage(language) ? language : initialLanguage(),
      apiToday(),
    )
  }
  let memory = start()

  const inMemory: Middleware = {
    async onRequest({ request, schemaPath, params }) {
      return response(
        memory.request(request.method as Method, schemaPath, {
          params: params as RequestInit['params'],
          body: await bodyOf(request.clone()),
        }),
      )
    },
  }
  api.use(inMemory)

  // What the invented person wrote is in one language, so the other one starts the demo over.
  const queryClient = createQueryClient()
  const startOver = () => {
    memory = start()
    void queryClient.resetQueries()
  }
  i18n.on('languageChanged', startOver)

  const router = createBrowserRouter([appRoute], { basename: demoPath })
  return {
    app: (
      <DemoContext value={true}>
        <QueryClientProvider client={queryClient}>
          <RouterProvider router={router} />
        </QueryClientProvider>
      </DemoContext>
    ),
    close: () => {
      api.eject(inMemory)
      i18n.off('languageChanged', startOver)
      router.dispose()
    },
  }
}

/** What was sent: a statement's bytes, whatever their encoding, or else JSON. */
async function bodyOf(request: Request): Promise<unknown> {
  if (request.headers.get('Content-Type') === 'text/csv') {
    return new Uint8Array(await request.arrayBuffer())
  }
  const text = await request.text()
  return text === '' ? undefined : JSON.parse(text)
}

/** The answer as it would come from the network. */
function response({ status, data, code }: FakeAnswer) {
  if (status >= 300) {
    return Response.json({ title: 'Error', status, code }, { status })
  }
  if (data === undefined) {
    return new Response(null, { status })
  }
  return data instanceof Blob
    ? new Response(data, { status })
    : Response.json(data, { status })
}
