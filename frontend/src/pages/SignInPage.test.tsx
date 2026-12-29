import { fireEvent, screen } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { mockApi } from '@/test/mockApi'
import { renderApp } from '@/test/renderApp'

describe('SignInPage', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    mockApi({ user: null })
  })

  it('replaces the app when there is no session', async () => {
    renderApp('/accounts')

    expect(
      await screen.findByRole('heading', {
        level: 1,
        name: 'Sign in to MoneyTrail',
      }),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('navigation', { name: 'Main' }),
    ).not.toBeInTheDocument()
  })

  it('starts Google sign-in on the API with a full page navigation', async () => {
    renderApp('/')

    const link = await screen.findByRole('link', {
      name: 'Continue with Google',
    })
    expect(link).toHaveAttribute(
      'href',
      `${window.location.origin}/oauth2/authorization/google`,
    )
  })

  it('leads to the demo, for who has no account', async () => {
    renderApp('/')

    expect(
      await screen.findByRole('link', { name: 'Try the demo' }),
    ).toHaveAttribute('href', '/demo')
  })

  it('explains a failed sign-in', async () => {
    renderApp('/?sign-in=failed')

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Signing in did not work',
    )
  })

  it('tells someone who is not invited, in English and Portuguese', async () => {
    renderApp('/?sign-in=not-invited')

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'only open to invited people',
    )

    fireEvent.click(screen.getByRole('button', { name: 'Português' }))

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'só está aberto a quem foi convidado',
    )
  })

  it('shows no message without a reason it knows', async () => {
    renderApp('/?sign-in=something-else')

    await screen.findByRole('link', { name: 'Continue with Google' })
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('links to the privacy page', async () => {
    renderApp('/')

    fireEvent.click(await screen.findByRole('link', { name: 'Privacy' }))

    expect(
      await screen.findByRole('heading', { level: 1, name: 'Privacy' }),
    ).toBeInTheDocument()
  })

  it('switches to Portuguese with the toggle and remembers it', async () => {
    renderApp('/')

    fireEvent.click(await screen.findByRole('button', { name: 'Português' }))

    expect(
      await screen.findByRole('heading', {
        level: 1,
        name: 'Entrar no MoneyTrail',
      }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('link', { name: 'Continuar com o Google' }),
    ).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Português' })).toHaveAttribute(
      'aria-pressed',
      'true',
    )
    expect(screen.getByRole('button', { name: 'English' })).toHaveAttribute(
      'aria-pressed',
      'false',
    )
    expect(document.documentElement).toHaveAttribute('lang', 'pt-PT')
    expect(localStorage.getItem('moneytrail.language')).toBe('pt-PT')
  })
})
