import { createContext, useContext } from 'react'

/** Where the demo lives: the whole app under it, on invented data (ADR-0023). */
export const demoPath = '/demo'

/** Whether `pathname` is a page of the demo, which then opens instead of the app. */
export function isInDemo(pathname: string) {
  return pathname === demoPath || pathname.startsWith(`${demoPath}/`)
}

export const DemoContext = createContext(false)

/** Whether the page is in the demo, which leaves out what only the real app can do. */
export function useDemo() {
  return useContext(DemoContext)
}
