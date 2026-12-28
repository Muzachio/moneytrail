/**
 * Query options for the requests the whole app waits for. A deploy leaves the API without a machine
 * for about 30 seconds (docs/deploy.md) and a phone loses a request now and then, so they are tried
 * again after 1, 2 and 4 seconds and then every 5, 32 seconds in all, before they count as failed.
 */
export const deployRetries = {
  retry: 8,
  retryDelay: (attempt: number) => Math.min(1000 * 2 ** attempt, 5000),
}
