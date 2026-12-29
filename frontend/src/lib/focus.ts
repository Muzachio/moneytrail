/**
 * For a dialog's `onCloseAutoFocus`: puts the focus back on the button that opened it.
 *
 * Radix does that by itself only for a `DialogTrigger`. These dialogs open from a row's menu, whose
 * item is gone once the menu closes, or from more than one button, so without this the focus
 * would land on the page's body and a keyboard user would start again from the top.
 *
 * With more than one opener, the first still on the page gets it: what opened the dialog can be gone
 * by the time it closes, such as an offer the person has just accepted.
 */
export function returnFocus(
  event: Event,
  ...openers: (HTMLElement | null | undefined)[]
) {
  const opener = openers.find((element) => element?.isConnected)
  if (opener) {
    event.preventDefault()
    opener.focus()
  }
}
