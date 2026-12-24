import { useTranslation } from 'react-i18next'
import { Link } from 'react-router'
import { cn } from '@/lib/utils'

/**
 * The Transactions page's two tabs, as in the design canvas: All transactions and Recurring. Each
 * is a page of its own, with its own address, so the back button and a link reach either.
 */
export function TransactionTabs({ current }: { current: 'all' | 'recurring' }) {
  const { t } = useTranslation()
  const tabs = [
    { id: 'all', to: '/transactions', label: t('transactions.tabs.all') },
    {
      id: 'recurring',
      to: '/transactions/recurring',
      label: t('transactions.tabs.recurring'),
    },
  ] as const
  return (
    <nav
      aria-label={t('transactions.tabs.label')}
      className="flex gap-0.5 self-start rounded-[10px] bg-muted p-[3px]"
    >
      {tabs.map((tab) => (
        <Link
          key={tab.id}
          to={tab.to}
          aria-current={tab.id === current ? 'page' : undefined}
          className={cn(
            'inline-flex h-8.5 items-center rounded-lg px-3.5 font-medium text-muted-foreground transition-colors outline-none hover:text-foreground focus-visible:ring-3 focus-visible:ring-ring/50',
            tab.id === current && 'bg-background text-foreground shadow-xs',
          )}
        >
          {tab.label}
        </Link>
      ))}
    </nav>
  )
}
