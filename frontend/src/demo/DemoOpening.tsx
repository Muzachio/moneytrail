import { useTranslation } from 'react-i18next'

/** While the demo's code is on its way, or when it did not arrive. */
export function DemoOpening({ failed = false }: { failed?: boolean }) {
  const { t } = useTranslation()
  return (
    <main className="px-4 py-12 text-center text-muted-foreground">
      <p role={failed ? 'alert' : 'status'}>
        {failed ? t('demo.loadFailed') : t('demo.loading')}
      </p>
      {failed && (
        <a href="/" className="mt-3 inline-block underline underline-offset-4">
          {t('demo.leave')}
        </a>
      )}
    </main>
  )
}
