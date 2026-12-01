import type { LucideProps } from 'lucide-react'
import { createElement } from 'react'
import {
  type ExpenseCategoryRef,
  expenseCategoryIcon,
} from '@/lib/groupExpenses'

/**
 * The icon of a group expense's category: a known category's fixed one, or the one the group's own
 * category has. Drawn with `createElement`, since the icon is looked up from the category: one of a
 * fixed set of components, never one made while rendering.
 */
export function GroupCategoryIcon({
  category,
  ...props
}: { category: ExpenseCategoryRef } & LucideProps) {
  return createElement(expenseCategoryIcon(category), props)
}
