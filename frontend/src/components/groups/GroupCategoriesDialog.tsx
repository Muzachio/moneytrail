import { Plus } from 'lucide-react'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import {
  type GroupCategory,
  useCreateGroupCategory,
  useGroupCategories,
  useUpdateGroupCategory,
} from '@/api/groupCategories'
import type { Group } from '@/api/groups'
import { ArchivedSection } from '@/components/ArchivedSection'
import { NameDialog } from '@/components/NameDialog'
import { LoadFailed } from '@/components/QueryState'
import { RowMenu } from '@/components/RowMenu'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { categoryIcon, defaultIcon } from '@/lib/categories'
import { returnFocus } from '@/lib/focus'
import { apiErrorMessage } from '@/lib/forms'
import { groupCategoryNameError, isKnownExpenseName } from '@/lib/groupExpenses'

/** A known name typed in the app's language, refused before it reaches the API. */
class KnownNameError extends Error {}

/** What the name dialog is for, and the button that opened it, to give the focus back to. */
type Editing = { opener: HTMLElement | null } & (
  { action: 'add' } | { action: 'edit'; category: GroupCategory }
)

/**
 * The group's own categories (#132): adding, renaming, changing the icon, archiving and restoring,
 * by any member. The design canvas has no screen for them, so they follow the categories on the
 * accounts page. Opened from the group's menu.
 */
export function GroupCategoriesDialog({
  open,
  onOpenChange,
  group,
  returnFocusTo,
}: {
  open: boolean
  onOpenChange: (open: boolean) => void
  group: Group
  returnFocusTo?: HTMLElement | null
}) {
  const { t } = useTranslation()
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent
        aria-describedby={undefined}
        className="flex max-h-[calc(100svh-2rem)] flex-col gap-0 p-0 sm:max-w-120"
        onCloseAutoFocus={(event) => returnFocus(event, returnFocusTo)}
      >
        <DialogHeader className="px-5 pt-5 pb-3 sm:px-6">
          <DialogTitle className="text-lg font-semibold">
            {t('groupCategories.title')}
          </DialogTitle>
          <p className="text-[13px] text-muted-foreground">
            {t('groupCategories.lead')}
          </p>
        </DialogHeader>
        <div className="min-h-0 flex-1 overflow-y-auto px-5 pb-5 sm:px-6">
          <GroupCategoryList groupId={group.id} />
        </div>
      </DialogContent>
    </Dialog>
  )
}

function GroupCategoryList({ groupId }: { groupId: string }) {
  const { t } = useTranslation()
  const categories = useGroupCategories(groupId)
  const create = useCreateGroupCategory(groupId)
  const update = useUpdateGroupCategory(groupId)
  const archive = useUpdateGroupCategory(groupId)
  const [editing, setEditing] = useState<Editing | null>(null)
  // Kept while the dialog closes, so its title and fields do not change during the animation.
  const [lastEditing, setLastEditing] = useState<Editing | null>(null)
  const edit = (next: Editing) => {
    setEditing(next)
    setLastEditing(next)
  }

  if (categories.isPending) {
    return (
      <p role="status" className="py-3 text-muted-foreground">
        {t('groupCategories.loading')}
      </p>
    )
  }
  if (categories.isError) {
    return (
      <LoadFailed onRetry={() => void categories.refetch()}>
        {t('groupCategories.loadFailed')}
      </LoadFailed>
    )
  }

  const active = categories.data.filter((category) => !category.archived)
  const archived = categories.data.filter((category) => category.archived)
  const failed = archive.isError
    ? categories.data.find(({ id }) => id === archive.variables.id)
    : undefined
  const dialog = editing ?? lastEditing

  return (
    <div className="flex flex-col gap-4">
      {failed && archive.isError && (
        <p
          role="alert"
          className="rounded-lg bg-destructive/10 px-3 py-2.5 text-destructive"
        >
          {archive.variables.archived
            ? t('groupCategories.archiveFailed', { name: failed.name })
            : t('groupCategories.restoreFailed', { name: failed.name })}{' '}
          {groupCategoryNameError(archive.error, t) ??
            apiErrorMessage(archive.error, t)}
        </p>
      )}
      <section className="rounded-xl border bg-card">
        {active.length === 0 ? (
          <p className="px-4 py-3 text-muted-foreground">
            {t('groupCategories.none')}
          </p>
        ) : (
          <ul className="divide-y divide-border/60">
            {active.map((category) => {
              const Icon = categoryIcon(category)
              return (
                <li
                  key={category.id}
                  className="flex items-center gap-3 py-1.5 pr-2 pl-4"
                >
                  <span className="grid size-8 flex-none place-items-center rounded-lg bg-muted text-foreground/80">
                    <Icon aria-hidden className="size-4" />
                  </span>
                  <span className="min-w-0 flex-1 font-medium wrap-break-word">
                    {category.name}
                  </span>
                  <RowMenu
                    label={t('rowMenu.label', { name: category.name })}
                    renameLabel={t('rowMenu.edit')}
                    archiveHint={t('groupCategories.archiveHint')}
                    onRename={(opener) =>
                      edit({ action: 'edit', category, opener })
                    }
                    onArchive={() =>
                      archive.mutate({ id: category.id, archived: true })
                    }
                  />
                </li>
              )
            })}
          </ul>
        )}
        <div className="border-t p-2">
          <Button
            variant="ghost"
            size="lg"
            className="w-full justify-start text-foreground/75"
            onClick={(event) =>
              edit({ action: 'add', opener: event.currentTarget })
            }
          >
            <Plus aria-hidden />
            {t('groupCategories.new')}
          </Button>
        </div>
      </section>
      {archived.length > 0 && (
        <ArchivedSection
          headingLevel={3}
          title={t('groupCategories.archivedTitle', { count: archived.length })}
        >
          <ul className="divide-y divide-border/60 rounded-xl border bg-card">
            {archived.map((category) => {
              const Icon = categoryIcon(category)
              return (
                <li
                  key={category.id}
                  className="flex items-center gap-3 px-4 py-2.5"
                >
                  <span className="grid size-8 flex-none place-items-center rounded-lg bg-muted text-muted-foreground">
                    <Icon aria-hidden className="size-4" />
                  </span>
                  <span className="min-w-0 flex-1 truncate font-medium text-foreground/75">
                    {category.name}
                  </span>
                  <Button
                    variant="outline"
                    size="lg"
                    aria-label={t('categories.restoreNamed', {
                      name: category.name,
                    })}
                    disabled={
                      archive.isPending && archive.variables.id === category.id
                    }
                    onClick={() =>
                      archive.mutate({ id: category.id, archived: false })
                    }
                  >
                    {t('categories.restore')}
                  </Button>
                </li>
              )
            })}
          </ul>
        </ArchivedSection>
      )}

      <NameDialog
        open={editing !== null}
        onOpenChange={(isOpen) => {
          if (!isOpen) {
            setEditing(null)
          }
        }}
        title={
          dialog?.action === 'edit'
            ? t('categories.editTitle')
            : t('groupCategories.new')
        }
        submitLabel={
          dialog?.action === 'edit' ? t('common.save') : t('categories.add')
        }
        initialName={dialog?.action === 'edit' ? dialog.category.name : ''}
        initialIcon={
          dialog?.action === 'edit' ? dialog.category.icon : defaultIcon
        }
        onSave={async ({ name, icon }) => {
          if (isKnownExpenseName(name, t)) {
            throw new KnownNameError()
          }
          if (dialog?.action === 'edit') {
            const { category } = dialog
            const change = {
              ...(name.trim() !== category.name ? { name: name.trim() } : {}),
              ...(icon !== undefined && icon !== category.icon ? { icon } : {}),
            }
            // The API wants at least one change (GroupCategoryUpdate); saving none just closes.
            if (Object.keys(change).length > 0) {
              await update.mutateAsync({ id: category.id, ...change })
            }
          } else {
            await create.mutateAsync({ name: name.trim(), icon })
          }
        }}
        nameError={(error) =>
          error instanceof KnownNameError
            ? t('groupCategories.nameKnown')
            : groupCategoryNameError(error, t)
        }
        returnFocusTo={dialog?.opener}
      />
    </div>
  )
}
