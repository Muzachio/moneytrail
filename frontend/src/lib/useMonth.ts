import { useSearchParams } from 'react-router'
import { isMonth, type Month } from '@/lib/dates'

/**
 * The month in the page's address, `?month=2026-09`, so that a reload or Back shows the same one.
 * The current month, `latest`, is the default and is not written; a month after it has nothing to
 * show.
 */
export function useMonth(latest: Month) {
  const [params, setParams] = useSearchParams()
  const asked = params.get('month') ?? ''
  const month = isMonth(asked) && asked <= latest ? asked : latest
  const change = (next: Month) =>
    // Switching months changes the view, not the place: Back leaves the page.
    setParams(next === latest ? {} : { month: next }, { replace: true })
  return { month, change }
}
