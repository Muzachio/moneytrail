package io.github.muzachio.moneytrail.personal.internal;

import static java.util.stream.Collectors.toMap;

import io.github.muzachio.moneytrail.ledger.Account;
import io.github.muzachio.moneytrail.ledger.AccountKind;
import io.github.muzachio.moneytrail.ledger.EntryFilter;
import io.github.muzachio.moneytrail.ledger.EntryPage;
import io.github.muzachio.moneytrail.ledger.EntryPosition;
import io.github.muzachio.moneytrail.ledger.JournalEntry;
import io.github.muzachio.moneytrail.ledger.Ledger;
import io.github.muzachio.moneytrail.ledger.LedgerOwner;
import io.github.muzachio.moneytrail.ledger.LedgerService;
import io.github.muzachio.moneytrail.ledger.Posting;
import io.github.muzachio.moneytrail.personal.AccountMovement;
import io.github.muzachio.moneytrail.personal.AccountUse;
import io.github.muzachio.moneytrail.personal.CategoryLabel;
import io.github.muzachio.moneytrail.personal.CategoryNames;
import io.github.muzachio.moneytrail.personal.PersonalLedgerQueries;
import io.github.muzachio.moneytrail.personal.TransactionOrigin;
import io.github.muzachio.moneytrail.personal.TransactionType;
import io.github.muzachio.moneytrail.personal.TranslatedName;
import io.github.muzachio.moneytrail.shared.Money;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Currency;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
class DefaultPersonalLedgerQueries implements PersonalLedgerQueries {

    /** Entries read at once, as the export reads them. */
    private static final int PAGE_SIZE = 500;

    private final LedgerService ledger;
    private final Categories categories;
    private final TransactionOrigins origins;

    DefaultPersonalLedgerQueries(LedgerService ledger, Categories categories, TransactionOrigins origins) {
        this.ledger = ledger;
        this.categories = categories;
        this.origins = origins;
    }

    @Override
    public Optional<UUID> ledgerOf(UUID userId) {
        return ledger.findLedger(LedgerOwner.user(userId)).map(Ledger::id);
    }

    @Override
    public Currency currency() {
        return PersonalLedgers.CURRENCY;
    }

    /** {@link Categories#inLedger} decides the label, so it is the same as the categories endpoint's. */
    @Override
    public Map<UUID, CategoryLabel> categoryLabels(UUID ledgerId) {
        return categories.inLedger(ledgerId).stream().collect(toMap(UserCategory::id, category -> {
            KnownName key = category.key();
            return new CategoryLabel(
                    key == null ? null : key.key(),
                    category.name(),
                    category.icon().value());
        }));
    }

    @Override
    public Optional<TranslatedName> categoryName(UUID ledgerId, UUID categoryId) {
        return categories.inLedger(ledgerId).stream()
                .filter(category -> category.id().equals(categoryId))
                .map(UserCategory::translatedName)
                .findFirst();
    }

    /** {@link UserAccount.Type#of} decides which accounts are the user's, as for the accounts endpoint. */
    @Override
    public Map<UUID, AccountUse> accountUses(UUID ledgerId) {
        Map<UUID, AccountUse> uses = new HashMap<>();
        for (Account account : ledger.accounts(ledgerId)) {
            UserAccount.Type.of(account).ifPresent(type -> uses.put(account.id(), type.use()));
        }
        return uses;
    }

    @Override
    public Map<UUID, TransactionType> activeCategories(UUID ledgerId) {
        Map<UUID, TransactionType> categories = new HashMap<>();
        for (Account account : ledger.accounts(ledgerId)) {
            if (!account.archived()) {
                switch (account.kind()) {
                    case EXPENSE -> categories.put(account.id(), TransactionType.EXPENSE);
                    case INCOME -> categories.put(account.id(), TransactionType.INCOME);
                    default -> {}
                }
            }
        }
        return categories;
    }

    @Override
    public CategoryNames activeCategoryNames(UUID ledgerId) {
        return ActiveCategoryNames.of(categories.inLedger(ledgerId));
    }

    /** Opening balances post to {@code EQUITY} and are never transactions, as in the list. */
    @Override
    public List<AccountMovement> movements(UUID ledgerId, UUID accountId, LocalDate from, LocalDate to) {
        EntryFilter filter =
                new EntryFilter(ledgerId, from, to, Set.of(accountId), null, Set.of(AccountKind.EQUITY), null);
        List<AccountMovement> movements = new ArrayList<>();
        EntryPosition after = null;
        do {
            EntryPage page = ledger.entries(filter, after, PAGE_SIZE);
            Map<UUID, TransactionOrigin> found =
                    origins.of(page.entries().stream().map(JournalEntry::id).toList());
            for (JournalEntry entry : page.entries()) {
                TransactionOrigin origin = found.get(entry.id());
                movements.add(new AccountMovement(
                        entry.id(),
                        entry.occurredOn(),
                        entry.description(),
                        movedIn(accountId, entry),
                        origin == null ? null : origin.kind()));
            }
            after = page.next();
        } while (after != null);
        return movements;
    }

    private static Money movedIn(UUID accountId, JournalEntry entry) {
        return entry.postings().stream()
                .filter(posting -> posting.accountId().equals(accountId))
                .map(Posting::amount)
                .reduce(Money.zero(PersonalLedgers.CURRENCY), Money::plus);
    }

    /** The default an account is never changes: its subtype keeps the key it started with. */
    @Override
    public Optional<UUID> refundsCategory(UUID ledgerId) {
        return ledger.accounts(ledgerId).stream()
                .filter(account -> DefaultCategory.of(account.kind(), account.subtype())
                        .filter(DefaultCategory.REFUNDS::equals)
                        .isPresent())
                .map(Account::id)
                .findFirst();
    }
}
