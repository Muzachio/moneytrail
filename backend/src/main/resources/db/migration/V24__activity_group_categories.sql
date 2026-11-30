-- The activity feed (V20) for the categories of #132: an expense's category is one of every expense
-- key the app knows, or one of the group's own (V23). For the group's own, an item keeps the name and
-- icon the category had when it happened, as it keeps everything else it shows (ADR-0014), so
-- renaming the category later leaves the items already written as they were. The id is kept with
-- them, so the app could still tell which category it was, but without a foreign key: like the rest
-- of an item, it is a copy of what the event said, not a link into the groups module's tables.
ALTER TABLE activity_items
    DROP CONSTRAINT activity_items_category_check,
    DROP CONSTRAINT activity_items_previous_category_check,
    ADD CONSTRAINT activity_items_category_check CHECK (category IN (
        'housing', 'food', 'transport', 'bills', 'shopping', 'leisure', 'health', 'other',
        'groceries', 'restaurants', 'rent', 'condo-fees', 'electricity', 'water', 'gas',
        'phone-internet', 'subscriptions', 'fuel', 'tolls', 'insurance', 'pharmacy',
        'personal-care', 'clothes', 'gym', 'education', 'kids', 'pets', 'travel', 'gifts-given',
        'taxes')),
    ADD CONSTRAINT activity_items_previous_category_check CHECK (previous_category IN (
        'housing', 'food', 'transport', 'bills', 'shopping', 'leisure', 'health', 'other',
        'groceries', 'restaurants', 'rent', 'condo-fees', 'electricity', 'water', 'gas',
        'phone-internet', 'subscriptions', 'fuel', 'tolls', 'insurance', 'pharmacy',
        'personal-care', 'clothes', 'gym', 'education', 'kids', 'pets', 'travel', 'gifts-given',
        'taxes')),
    ADD COLUMN group_category_id            uuid,
    ADD COLUMN group_category_name          text,
    ADD COLUMN group_category_icon          text,
    ADD COLUMN previous_group_category_id   uuid,
    ADD COLUMN previous_group_category_name text,
    ADD COLUMN previous_group_category_icon text,
    -- A group's category comes whole, id, name and icon, and never next to a known key.
    ADD CONSTRAINT activity_items_group_category_check CHECK (
        num_nulls(group_category_id, group_category_name, group_category_icon) IN (0, 3)
        AND (group_category_id IS NULL OR category IS NULL)),
    ADD CONSTRAINT activity_items_previous_group_category_check CHECK (
        num_nulls(previous_group_category_id, previous_group_category_name, previous_group_category_icon) IN (0, 3)
        AND (previous_group_category_id IS NULL OR previous_category IS NULL)),
    -- The API's CategoryIcon list (V22).
    ADD CONSTRAINT activity_items_group_category_icon_check CHECK (group_category_icon IN (
        'house', 'utensils', 'tram-front', 'receipt', 'shopping-bag', 'ticket', 'heart', 'tag',
        'banknote', 'rotate-ccw', 'gift', 'car', 'fuel', 'plane', 'coffee', 'shirt', 'smartphone',
        'graduation-cap', 'baby', 'paw-print', 'dumbbell', 'wrench', 'piggy-bank', 'briefcase',
        'shopping-cart', 'utensils-crossed', 'key-round', 'building', 'zap', 'droplet', 'flame',
        'repeat', 'shield', 'pill', 'sparkles', 'landmark')),
    ADD CONSTRAINT activity_items_previous_group_category_icon_check CHECK (previous_group_category_icon IN (
        'house', 'utensils', 'tram-front', 'receipt', 'shopping-bag', 'ticket', 'heart', 'tag',
        'banknote', 'rotate-ccw', 'gift', 'car', 'fuel', 'plane', 'coffee', 'shirt', 'smartphone',
        'graduation-cap', 'baby', 'paw-print', 'dumbbell', 'wrench', 'piggy-bank', 'briefcase',
        'shopping-cart', 'utensils-crossed', 'key-round', 'building', 'zap', 'droplet', 'flame',
        'repeat', 'shield', 'pill', 'sparkles', 'landmark'));
