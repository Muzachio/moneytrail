-- Categories of a group's own (#132, ADR-0016): any member creates one for a kind of expense the
-- app's list lacks ("Culture"), and every member can then use it. Only the groups module writes this
-- table. A category is a label, never a ledger account: a group's ledger has only its members'
-- accounts, which is why their balances always add up to zero (ADR-0012).
CREATE TABLE group_categories (
    id          uuid        PRIMARY KEY DEFAULT uuidv7(),
    group_id    uuid        NOT NULL REFERENCES groups (id),
    name        text        NOT NULL,
    -- The API's CategoryIcon list, as for a person's own categories (V22).
    icon        text        NOT NULL CONSTRAINT group_categories_icon_check CHECK (icon IN (
        'house', 'utensils', 'tram-front', 'receipt', 'shopping-bag', 'ticket', 'heart', 'tag',
        'banknote', 'rotate-ccw', 'gift', 'car', 'fuel', 'plane', 'coffee', 'shirt', 'smartphone',
        'graduation-cap', 'baby', 'paw-print', 'dumbbell', 'wrench', 'piggy-bank', 'briefcase',
        'shopping-cart', 'utensils-crossed', 'key-round', 'building', 'zap', 'droplet', 'flame',
        'repeat', 'shield', 'pill', 'sparkles', 'landmark')),
    created_by  uuid        NOT NULL REFERENCES users (id),
    created_at  timestamptz NOT NULL DEFAULT now(),
    -- An archived category keeps its expenses, but new expenses and corrections cannot pick it.
    archived_at timestamptz
);

-- A group's list, in the order its categories were created: ids are UUIDv7.
CREATE INDEX group_categories_group_idx ON group_categories (group_id, id);

-- Names are unique among a group's active categories, ignoring case, as a person's are (V8): a
-- unique index, so two members creating the same name at once cannot both succeed. pg_c_utf8's
-- lower() folds every Unicode letter whatever the database's locale.
CREATE UNIQUE INDEX group_categories_name_key
    ON group_categories (group_id, lower(name COLLATE pg_c_utf8))
    WHERE archived_at IS NULL;

-- An expense's category (V18) is now one of every expense key the app knows, or one of the group's
-- own: one of the two, never both. A row is still never changed: a correction is a new entry with a
-- row of its own, so the trail shows each version's category. That a group's category belongs to the
-- expense's group is checked by the groups module, which posts both.
ALTER TABLE expense_categories
    DROP CONSTRAINT expense_categories_category_check,
    ALTER COLUMN category DROP NOT NULL,
    ADD COLUMN group_category_id uuid REFERENCES group_categories (id),
    ADD CONSTRAINT expense_categories_category_check CHECK (category IN (
        'housing', 'food', 'transport', 'bills', 'shopping', 'leisure', 'health', 'other',
        'groceries', 'restaurants', 'rent', 'condo-fees', 'electricity', 'water', 'gas',
        'phone-internet', 'subscriptions', 'fuel', 'tolls', 'insurance', 'pharmacy',
        'personal-care', 'clothes', 'gym', 'education', 'kids', 'pets', 'travel', 'gifts-given',
        'taxes')),
    ADD CONSTRAINT expense_categories_one_category CHECK (num_nonnulls(category, group_category_id) = 1);
