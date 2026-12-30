import { Bell } from 'lucide-react'
import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import {
  useDeviceNotifications,
  useTurnOffNotifications,
  useTurnOnNotifications,
} from '@/api/notifications'
import { LoadFailed } from '@/components/QueryState'
import { Switch } from '@/components/ui/switch'
import { apiToday, formatMonthName, monthOf } from '@/lib/dates'
import { apiErrorMessage } from '@/lib/forms'
import { isIos, isStandalone } from '@/pwa/install'
import { IosInstallSteps } from '@/pwa/InstallPrompt'

/**
 * The switch of the budget alerts on this device (ADR-0022), where the design canvas drew one for
 * emails. Where it cannot be turned on, it says why and what to do instead.
 */
export function NotificationsCard() {
  const { t } = useTranslation()
  const device = useDeviceNotifications()
  const turnOn = useTurnOnNotifications()
  const turnOff = useTurnOffNotifications()
  const titleId = useId()
  const textId = useId()
  const state = device.data?.state
  const change = (on: boolean) => {
    turnOn.reset()
    turnOff.reset()
    if (on) {
      // Asked here, in the tap itself: Safari turns down a question that comes any later.
      turnOn.mutate(Notification.requestPermission())
    } else if (device.data?.state === 'on') {
      turnOff.mutate(device.data.id)
    }
  }
  const error = turnOn.error ?? turnOff.error

  return (
    <section
      aria-labelledby={titleId}
      className="flex flex-col gap-3 rounded-[14px] border bg-card px-5 py-4.5"
    >
      <div className="flex items-start justify-between gap-3">
        <div>
          <h2 id={titleId} className="text-[15px] font-semibold">
            {t('notifications.title')}
          </h2>
          <p className="mt-0.5 text-[13px] text-muted-foreground">
            {t('notifications.when')}
          </p>
        </div>
        <Switch
          aria-labelledby={titleId}
          aria-describedby={textId}
          className="mt-0.5"
          checked={state === 'on'}
          disabled={
            (state !== 'on' && state !== 'off') ||
            turnOn.isPending ||
            turnOff.isPending
          }
          onCheckedChange={change}
        />
      </div>
      <div
        id={textId}
        role="status"
        className="flex flex-col gap-2 text-[13px] text-foreground/70"
      >
        {turnOn.isPending ? (
          <p>{t('notifications.asking')}</p>
        ) : state === undefined ? (
          !device.isError && <p>{t('notifications.checking')}</p>
        ) : state === 'install' ? (
          <>
            <p>{t('notifications.install.why')}</p>
            <IosInstallSteps className="text-[13px]" />
            <p>{t('notifications.install.then')}</p>
          </>
        ) : state === 'blocked' ? (
          <>
            <p>{t('notifications.blocked.why')}</p>
            <p>{t(`notifications.blocked.${settingsPlace()}`)}</p>
          </>
        ) : (
          <p>{t(`notifications.${state}`)}</p>
        )}
      </div>
      {device.isError && (
        <LoadFailed onRetry={() => void device.refetch()}>
          {t('notifications.checkFailed')}
        </LoadFailed>
      )}
      {error !== null && (
        <p role="alert" className="text-[13px] text-destructive">
          {error instanceof DOMException
            ? t('notifications.browserFailed')
            : apiErrorMessage(error, t)}
        </p>
      )}
      {(state === 'on' || state === 'off') && <Example />}
    </section>
  )
}

/** Where this device keeps the permission: its own settings for an installed app, else the page's. */
function settingsPlace() {
  if (!isStandalone()) {
    return 'browser'
  }
  return isIos() ? 'ios' : 'installed'
}

/** An alert with the words the API sends (`BudgetAlerts`), and who delivers it. */
function Example() {
  const { t, i18n } = useTranslation()
  const language = i18n.resolvedLanguage ?? 'en'
  return (
    <>
      <div className="flex flex-col gap-1 rounded-[10px] border bg-muted/50 px-3.5 py-3">
        <p className="flex items-center gap-1.5 text-xs text-muted-foreground">
          <Bell aria-hidden className="size-3.5" />
          {t('notifications.example.title')}
        </p>
        <p className="font-semibold">{t('categories.names.food')}</p>
        <p className="text-[13px] text-foreground/70">
          {t('notifications.example.text', {
            month: formatMonthName(monthOf(apiToday()), language),
          })}
        </p>
      </div>
      <p className="text-xs text-muted-foreground">
        {t('notifications.delivery')}
      </p>
    </>
  )
}
