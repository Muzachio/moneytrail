import { fireEvent, screen } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { mockApi } from '@/test/mockApi'
import { renderApp } from '@/test/renderApp'

describe('PrivacyPage', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    mockApi({ user: null })
  })

  it('opens without a session and says what is kept, where and who sees it', async () => {
    renderApp('/privacy')

    expect(
      await screen.findByRole('heading', { level: 1, name: 'Privacy' }),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('heading', { name: 'Sign in to MoneyTrail' }),
    ).not.toBeInTheDocument()
    for (const title of [
      'What is stored',
      'Receipts you scan',
      'Bank statements you import',
      'Notifications',
      'Where',
      'Who can see it',
      'No ads, no trackers',
      'Asking for a copy or for deletion',
    ]) {
      expect(
        screen.getByRole('heading', { level: 2, name: title }),
      ).toBeInTheDocument()
    }
    expect(
      screen.getByText(/name, email address and profile photo/),
    ).toBeInTheDocument()
    expect(
      screen.getByText(/Neon .* Fly\.io, both in Frankfurt/),
    ).toBeInTheDocument()
    expect(screen.getByText(/Grafana Cloud, in the EU/)).toBeInTheDocument()
    expect(
      screen.getByText(/maintains MoneyTrail has technical access/),
    ).toBeInTheDocument()
    expect(screen.getByText(/done by hand/)).toBeInTheDocument()
    // What groups show to other people (#91, ADR-0013).
    expect(
      screen.getByText(
        "In a group, its members see your name and photo, and the group's expenses and payments. They never see your email or your own accounts and transactions.",
      ),
    ).toBeInTheDocument()
    // What is kept from a receipt, and that the person's own tax ID never leaves the device
    // (#140, ADR-0019).
    expect(
      screen.getByText(
        "From a receipt's QR code, MoneyTrail keeps the shop's tax ID, the document's type, number and unique code (ATCUD), its date, its VAT and its total, with the transaction you record. Nothing else in the code is kept, and neither is the code's text.",
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByText(
        'Your own tax ID (NIF) and country, when the receipt has them, are removed on your phone or computer before the code is sent. They never reach MoneyTrail.',
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByText(/read on your device and never uploaded/),
    ).toBeInTheDocument()
    expect(screen.getByText(/remembered for you alone/)).toBeInTheDocument()
    // How long a statement's file is kept, and what stays after it (#148, ADR-0021).
    expect(
      screen.getByText(
        'The statement file is deleted as soon as you import or discard it, and after 7 days at most.',
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByText(/The file's name, .* never leaves your device/),
    ).toBeInTheDocument()
    expect(screen.getByText(/a fingerprint of each row/)).toBeInTheDocument()
    // What is kept about a device, who delivers an alert and what it says (#143, ADR-0022).
    expect(
      screen.getByText(
        'Notifications are off until you turn them on for a phone or computer. MoneyTrail then keeps the address its browser gives for it, the keys that encrypt each notification and the language the app has there. Turning them off deletes all of it.',
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByText(
        'The company that makes the browser (Google, Apple, Mozilla or Microsoft) delivers them. It knows that MoneyTrail sent something to your device, and when, but cannot read it: only your device can.',
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByText(/the month and the percentage spent, never an amount/),
    ).toBeInTheDocument()
    expect(screen.getByText('Last updated: December 2026')).toBeInTheDocument()
  })

  it('reads in Portuguese', async () => {
    renderApp('/privacy')

    fireEvent.click(await screen.findByRole('button', { name: 'Português' }))

    expect(
      await screen.findByRole('heading', { level: 1, name: 'Privacidade' }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('heading', { level: 2, name: 'O que fica guardado' }),
    ).toBeInTheDocument()
    expect(screen.getByText(/feito à mão/)).toBeInTheDocument()
    expect(
      screen.getByText(
        'Num grupo, os membros veem o teu nome e a tua foto, e as despesas e os pagamentos do grupo. Nunca veem o teu email nem as tuas contas e movimentos pessoais.',
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('heading', { level: 2, name: 'Faturas que lês' }),
    ).toBeInTheDocument()
    expect(
      screen.getByText(
        'O teu NIF e o teu país, quando a fatura os tem, são retirados no teu telemóvel ou computador antes de o código ser enviado. Nunca chegam ao MoneyTrail.',
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByText(/guarda o NIF da loja, o tipo, o número/),
    ).toBeInTheDocument()
    expect(
      screen.getByText(
        'O ficheiro do extrato é apagado assim que o importas ou descartas, e ao fim de 7 dias no máximo.',
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('heading', { level: 2, name: 'Notificações' }),
    ).toBeInTheDocument()
    expect(
      screen.getByText(/mas não a consegue ler: só o teu dispositivo consegue/),
    ).toBeInTheDocument()
  })

  it('leads back to the sign-in page', async () => {
    renderApp('/privacy')

    fireEvent.click(
      await screen.findByRole('link', { name: 'Back to MoneyTrail' }),
    )

    expect(
      await screen.findByRole('heading', {
        level: 1,
        name: 'Sign in to MoneyTrail',
      }),
    ).toBeInTheDocument()
  })
})
