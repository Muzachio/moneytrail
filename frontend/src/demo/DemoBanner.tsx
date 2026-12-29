import { useTranslation } from 'react-i18next'

/** Over every page of the demo: that none of it is real, and the way out. */
export function DemoBanner() {
  const { t } = useTranslation()
  return (
    <aside
      aria-label={t('demo.label')}
      className="flex flex-wrap items-center justify-center gap-x-3 gap-y-0.5 border-b bg-primary px-4 py-2 text-center text-sm text-primary-foreground"
    >
      <span>{t('demo.banner')}</span>
      {/* A full page navigation: it leaves the demo's data and its answers behind. */}
      <a href="/" className="font-medium underline underline-offset-4">
        {t('demo.leave')}
      </a>
    </aside>
  )
}
