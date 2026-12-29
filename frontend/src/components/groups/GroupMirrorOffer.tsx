import { BookUser } from 'lucide-react'
import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import { useGroupMirror } from '@/api/groupMirror'
import type { Group } from '@/api/groups'
import { Button } from '@/components/ui/button'
import { useDemo } from '@/demo/mode'
import { dismissMirrorOffer, useMirrorOfferDismissed } from '@/lib/mirrorOffer'

/**
 * Offers to record the person's share of the group in their own accounts (#183), until they turn it
 * on or dismiss it. It counts only the expenses added from then on, so someone who finds it late, in
 * the group's menu, misses what they already spent. Accepting only opens the dialog that turns it on.
 */
export function GroupMirrorOffer({
  group,
  onAccept,
  onDismissed,
}: {
  group: Group
  onAccept: (opener: HTMLElement) => void
  onDismissed: () => void
}) {
  const { t } = useTranslation()
  const demo = useDemo()
  const titleId = useId()
  const mirror = useGroupMirror(group.id)
  const dismissed = useMirrorOfferDismissed(group.id)

  // Only once it is known to be off. An archived group takes no more expenses to record.
  if (mirror.data?.enabled !== false || dismissed || group.archived) {
    return null
  }

  return (
    <section
      aria-labelledby={titleId}
      className="flex items-start gap-3 rounded-2xl border bg-card p-4 sm:rounded-[14px] sm:p-5"
    >
      {/* On a phone the two buttons need its width to share one line. */}
      <span className="grid size-9 flex-none place-items-center rounded-full bg-muted text-foreground/75 max-sm:hidden">
        <BookUser aria-hidden className="size-4.5" />
      </span>
      <div className="flex min-w-0 flex-1 flex-col gap-3">
        <div className="flex flex-col gap-1">
          <h2 id={titleId} className="text-[15px] font-semibold">
            {t('groupMirror.offer.title')}
          </h2>
          <p className="text-sm text-muted-foreground">
            {t('groupMirror.offer.text')}
          </p>
        </div>
        <div className="flex flex-wrap gap-2">
          <Button size="lg" onClick={(event) => onAccept(event.currentTarget)}>
            {t('groupMirror.menu')}
          </Button>
          <Button
            size="lg"
            variant="ghost"
            onClick={() => {
              dismissMirrorOffer(group.id, { remember: !demo })
              onDismissed()
            }}
          >
            {t('groupMirror.offer.dismiss')}
          </Button>
        </div>
      </div>
    </section>
  )
}
