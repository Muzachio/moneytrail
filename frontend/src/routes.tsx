import type { RouteObject } from 'react-router'
import { AppLayout } from '@/components/AppLayout'
import { AccountsPage } from '@/pages/AccountsPage'
import { BudgetsPage } from '@/pages/BudgetsPage'
import { GroupExpenseSheet } from '@/pages/GroupExpenseSheet'
import { GroupPage } from '@/pages/GroupPage'
import { GroupPaymentSheet } from '@/pages/GroupPaymentSheet'
import { GroupsPage } from '@/pages/GroupsPage'
import {
  ImportStatementPage,
  NewStatementPage,
} from '@/pages/ImportStatementPage'
import { JoinPage } from '@/pages/JoinPage'
import { NotFoundPage } from '@/pages/NotFoundPage'
import { PrivacyPage } from '@/pages/PrivacyPage'
import { RecurringPage } from '@/pages/RecurringPage'
import { SummaryPage } from '@/pages/SummaryPage'
import { TransactionDetailSheet } from '@/pages/TransactionDetailSheet'
import { TransactionsPage } from '@/pages/TransactionsPage'

/** The app itself, for who is signed in. The demo has it too, under `/demo` (ADR-0023). */
export const appRoute: RouteObject = {
  path: '/',
  element: <AppLayout />,
  children: [
    { index: true, element: <SummaryPage /> },
    { path: 'accounts', element: <AccountsPage /> },
    { path: 'accounts/:accountId/import', element: <NewStatementPage /> },
    {
      path: 'accounts/:accountId/import/:importId',
      element: <ImportStatementPage />,
    },
    {
      path: 'transactions',
      element: <TransactionsPage />,
      children: [{ path: ':id', element: <TransactionDetailSheet /> }],
    },
    // The Transactions page's Recurring tab (#142), which a transaction's id never matches.
    { path: 'transactions/recurring', element: <RecurringPage /> },
    // Also the address a budget alert opens (ADR-0022), which the API sends with it.
    { path: 'budgets', element: <BudgetsPage /> },
    { path: 'groups', element: <GroupsPage /> },
    {
      path: 'groups/:id',
      element: <GroupPage />,
      children: [
        { path: 'expenses/:expenseId', element: <GroupExpenseSheet /> },
        { path: 'payments/:settlementId', element: <GroupPaymentSheet /> },
      ],
    },
    { path: '*', element: <NotFoundPage /> },
  ],
}

export const routes: RouteObject[] = [
  // Outside AppLayout, so it opens without a session: the sign-in page links to it.
  { path: '/privacy', element: <PrivacyPage /> },
  // Outside it too: an invite link opens it before the person has signed in (ADR-0013).
  { path: '/join', element: <JoinPage /> },
  appRoute,
]
