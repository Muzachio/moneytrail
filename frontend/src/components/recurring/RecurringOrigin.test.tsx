import { act, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { i18n } from '@/i18n/i18n'
import { mockApi, testTransaction } from '@/test/mockApi'
import { OCTOBER_25 } from '@/test/october'
import { octoberRules } from '@/test/recurringRules'
import { renderApp } from '@/test/renderApp'

const networkError = new TypeError('Failed to fetch')

describe('A transaction recorded by a recurring rule', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    vi.useFakeTimers({ now: OCTOBER_25, toFake: ['Date'] })
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  async function openSheet(description: string, data = octoberRules()) {
    const api = mockApi(data)
    const rendered = renderApp('/transactions')
    await screen.findByText(/transactions in October$/)
    fireEvent.click(
      screen.getByRole('link', { name: new RegExp(`^${description}`) }),
    )
    const sheet = await screen.findByRole('dialog', { name: description })
    return { ...data, ...api, ...rendered, sheet }
  }

  it('says so in the list', async () => {
    mockApi(octoberRules())
    renderApp('/transactions')
    await screen.findByText('9 transactions in October')

    const salary = screen.getByRole('link', { name: /^Salary/ })
    expect(
      within(salary).getByRole('img', { name: 'From a recurring rule' }),
    ).toBeVisible()
    expect(
      screen.getAllByRole('img', { name: 'From a recurring rule' }),
    ).toHaveLength(1)
  })

  it('shows the rule in its detail, with a link to it in the Recurring tab', async () => {
    const { sheet, router, salary } = await openSheet('Salary')

    const origin = await within(sheet).findByRole('region', {
      name: 'Recorded by a recurring rule',
    })
    expect(origin).toHaveTextContent(
      'RuleSalaryRepeatsEvery month on the 1stNext oneSunday 1 November 2026',
    )
    expect(origin).toHaveTextContent(
      'Editing or reversing this one changes only this one. The rule and its next transactions stay as they are.',
    )
    fireEvent.click(within(origin).getByRole('link', { name: 'Open the rule' }))

    expect(
      await screen.findByRole('heading', { level: 1, name: 'Recurring' }),
    ).toBeVisible()
    expect(router.state.location).toMatchObject({
      pathname: '/transactions/recurring',
      hash: `#rule-${salary.id}`,
    })
    await waitFor(() =>
      expect(document.activeElement).toHaveTextContent(
        'SalaryEvery month on the 1st',
      ),
    )
  })

  it('says when its rule is paused or has ended', async () => {
    const data = octoberRules()
    const fromRule = (description: string, sourceId: string) =>
      testTransaction({
        description,
        occurredOn: '2026-10-03',
        categoryId: data.category('health').id,
        accountId: data.checking.id,
        origin: { kind: 'RECURRING_RULE', sourceId },
      })
    data.transactions.push(
      fromRule('September gym', data.gym.id),
      fromRule('September phone', data.phone.id),
    )

    const { sheet } = await openSheet('September gym', data)
    expect(
      await within(sheet).findByRole('region', {
        name: 'Recorded by a recurring rule',
      }),
    ).toHaveTextContent('RuleGymRepeatsEvery month on the 3rdStatePaused')

    fireEvent.keyDown(document.activeElement!, { key: 'Escape' })
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    fireEvent.click(screen.getByRole('link', { name: /^September phone/ }))
    const phone = await screen.findByRole('dialog', {
      name: 'September phone',
    })
    expect(
      await within(phone).findByRole('region', {
        name: 'Recorded by a recurring rule',
      }),
    ).toHaveTextContent(
      'RulePhone planRepeatsEvery month on the 8thEnded on30 September 2026',
    )
  })

  it('says when the rule could not be loaded, and tries again', async () => {
    const data = octoberRules()
    const api = mockApi(data)
    const answer = api.get.getMockImplementation()!
    api.get.mockImplementation(((path: string, ...rest: unknown[]) =>
      path === '/v1/recurring-rules/{id}'
        ? Promise.reject(networkError)
        : (answer as (...args: unknown[]) => unknown)(path, ...rest)) as never)
    renderApp('/transactions')
    await screen.findByText('9 transactions in October')
    fireEvent.click(screen.getByRole('link', { name: /^Salary/ }))
    const sheet = await screen.findByRole('dialog', { name: 'Salary' })

    expect(
      await within(sheet).findByText(/^Could not load the rule\./),
    ).toBeVisible()
    api.get.mockImplementation(answer)
    fireEvent.click(within(sheet).getByRole('button', { name: 'Try again' }))
    expect(
      await within(sheet).findByRole('link', { name: 'Open the rule' }),
    ).toBeVisible()
  })

  it('speaks European Portuguese', async () => {
    await act(() => i18n.changeLanguage('pt-PT'))
    mockApi(octoberRules())
    renderApp('/transactions')
    await screen.findByText('9 movimentos em outubro')
    fireEvent.click(screen.getByRole('link', { name: /^Salary/ }))
    const sheet = await screen.findByRole('dialog', { name: 'Salary' })

    expect(
      await within(sheet).findByRole('region', {
        name: 'Registado por uma regra recorrente',
      }),
    ).toHaveTextContent('Todos os meses, no dia 1')
    expect(
      within(sheet).getByRole('link', { name: 'Abrir a regra' }),
    ).toBeVisible()
  })
})
