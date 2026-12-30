import { Archive, EllipsisVertical, FileUp, Pencil } from 'lucide-react'
import { useRef } from 'react'
import { useTranslation } from 'react-i18next'
import { Link } from 'react-router'
import { Button } from '@/components/ui/button'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'

/**
 * The "⋮" menu at the end of an account's or a category's row, with Rename and Archive as in the
 * design canvas, and an account's import.
 */
export function RowMenu({
  label,
  renameLabel,
  archiveHint,
  importLink,
  onRename,
  onArchive,
}: {
  /** Names the row, as "More actions for Wallet": every row has the same icon button. */
  label: string
  /** The first item's text, "Rename" unless the dialog it opens changes more than the name. */
  renameLabel?: string
  archiveHint: string
  /** Where a bank's statement is imported into the row's account. */
  importLink?: string
  /** Gets the menu's button, for the rename dialog to give focus back to when it closes. */
  onRename: (menuButton: HTMLElement | null) => void
  /** Left out for a row that is not archived here, such as a group's account (#94). */
  onArchive?: () => void
}) {
  const { t } = useTranslation()
  const button = useRef<HTMLButtonElement>(null)
  return (
    // Not modal: the rename dialog opens as the menu closes, and a modal menu would still be
    // locking the page outside it at that moment.
    <DropdownMenu modal={false}>
      <DropdownMenuTrigger asChild>
        <Button
          ref={button}
          variant="ghost"
          size="icon-lg"
          aria-label={label}
          className="flex-none text-foreground/70"
        >
          <EllipsisVertical aria-hidden />
        </Button>
      </DropdownMenuTrigger>
      <DropdownMenuContent align="end" className="w-58">
        <DropdownMenuItem onSelect={() => onRename(button.current)}>
          <Pencil aria-hidden />
          {renameLabel ?? t('rowMenu.rename')}
        </DropdownMenuItem>
        {importLink !== undefined && (
          <DropdownMenuItem asChild>
            <Link to={importLink}>
              <FileUp aria-hidden />
              {t('imports.action')}
            </Link>
          </DropdownMenuItem>
        )}
        {onArchive && (
          <DropdownMenuItem onSelect={onArchive} className="items-start">
            <Archive aria-hidden className="mt-0.5" />
            <span className="flex flex-col">
              {t('rowMenu.archive')}
              <span className="text-xs text-muted-foreground">
                {archiveHint}
              </span>
            </span>
          </DropdownMenuItem>
        )}
      </DropdownMenuContent>
    </DropdownMenu>
  )
}
