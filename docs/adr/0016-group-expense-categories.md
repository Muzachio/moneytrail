# ADR-0016: Group expense categories: every known one, and the group's own

- **Status:** Accepted
- **Date:** 2026-11-30
- **Related:** [ADR-0005](0005-events-and-outbox.md), [ADR-0012](0012-groups-on-the-ledger.md),
  [ADR-0014](0014-activity-feed-through-the-outbox.md),
  [ADR-0015](0015-group-shares-in-the-personal-ledger.md)

## Context
Since #117 a group expense says what it was for, with one of the eight default expense categories.
That fits a dinner, but not the other ways friends use a group: a couple tracks rent, groceries and
electricity every month, and a trip wants culture, gifts or travel. The app already knows thirty
expense categories by name in both languages (`CategoryKey`), and a group still needs a way to name
what no list foresees ("Culture", "Wedding"). #132 asks for both, without changing what keeps a
group's balances right.

## Decision

### Still labels, never ledger accounts
A category stays a label that `groups` keeps next to the expense (`expense_categories`, one row per
version), as #117 made it. A group's ledger keeps only its members' accounts, so every entry posts
member against member and their balances always add up to zero (ADR-0012). An `EXPENSE` account per
category would add a second kind of posting to every expense and give up that rule for nothing the
app needs: the sums per category (#133) are a `GROUP BY` over the labels.

### Every expense category the app knows
A group expense can use any of the thirty expense keys of `CategoryKey`, not only the eight defaults
(`GroupExpenseCategory` in the API). Their names are the ones the app already translates for personal
categories, so groups add no translations.

`groups` writes the thirty keys out itself (`KnownExpenseCategory`, with each one's English and
Portuguese names and icon), as it wrote the eight: it cannot read `personal.internal.KnownName`, and `personal` already
depends on `groups` for the mirror (ADR-0015), so the other way round would be a cycle. Moving the
list to `shared` was considered and left out: `KnownName` carries ledger account kinds and only
`personal` needs those. Instead a test in `personal.internal`, where both can be seen, fails when the
two lists differ in keys, English names or order, and other tests tie them to the API's enum and to
the database's checks.

### A fixed icon for each known category
Each known category has one icon, the same for every group: the eight defaults keep the ones a
person's defaults have, and each other category gets a picture of its own, so a group's list never
shows two known categories alike. The icon list (`CategoryIcon`) grows by twelve Lucide icons for
that (`shopping-cart` for groceries, `zap` for electricity, `landmark` for taxes, …), which people
can now pick for their own categories too.

### Categories of the group's own
- Any member can create one (a name and an icon), and rename it, change its icon, archive it or
  restore it. The group's categories belong to the group, as its expenses do: any member can edit
  any expense (ADR-0012), so a category kept to its creator would only get in the way.
- Names are unique among a group's active categories, ignoring case, through a partial unique index,
  so two members creating the same name at once cannot both succeed. An archived category frees its
  name, and restoring it fails while another active one has taken it.
- A name cannot be one of the known names, in either of the app's languages: the API compares it
  with their English and Portuguese names, ignoring case, accents and repeated spaces, and answers
  `group_category_name_known`, whatever language the client shows. For that `KnownExpenseCategory`
  keeps both names, and a test fails when they differ from the frontend's translations. The app
  also recognises the names in the language it is showing and picks the known category without
  asking.
- An archived category keeps its expenses, but new expenses and corrections cannot pick it. An
  expense that picks a category holds a share lock on its row until it commits, so archiving it
  waits instead of slipping in between the check and the insert.
- A category of another group answers like one that does not exist: `404` in a path, `422
  group_category_not_found` in an expense's body.

### Two shapes, and what each reader keeps
An expense's category is a known key or a group's category, one of the two: `category` or
`groupCategoryId` in a request (both or neither answer `400`), `category` or `groupCategory` (id,
name and icon) in a reply. The expense events carry the same value, `ExpenseCategory`, with the
group's category's name and icon at the time of the event.

- An expense shows a group's category with its **name and icon now**: renaming "Museums" to
  "Culture" renames it on every expense, which is what renaming a category means.
- The activity feed keeps the **name and icon of then**, as it keeps everything else it shows
  (ADR-0014): an item says what happened, in the words of that moment, and reading the feed never
  asks `groups`. Its columns hold a copy, without a foreign key into `groups`' tables.
- The mirror (ADR-0015) files a known category under the person's category with the same key, and a
  group's own, which no personal category can share, under the category chosen when the mirror was
  turned on.

### Events already in the outbox
Until #132 the category in an event was an enum, which the outbox stored as `"FOOD"`. An event still
waiting in `event_publication` when the new version starts must still be read, or its listeners
would fail for good. `ExpenseCategory` therefore reads that old string form too, and a test turns a
new event back into the old form and reads it.

## Consequences
- A couple or a trip can file every expense where it belongs, with the app's names in each
  language, and #133 can sum a group's spending by category.
- The known list is written in five places: `KnownName` (`personal`), `KnownExpenseCategory`
  (`groups`), the API's `CategoryKey` and `GroupExpenseCategory`, and the database's checks (V23,
  V24). Tests keep them equal; adding a known expense name means changing all of them, with a
  migration that replaces the checks.
- The feed may show an old name for a category that was renamed since. That is intended, and the id
  it keeps would let the app link the item to the category if it ever wants to.
- Personal categories can now use the twelve new icons; the database's check on `category_icons`
  was replaced (V22).
