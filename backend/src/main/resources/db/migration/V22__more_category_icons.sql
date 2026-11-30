-- Twelve more icons (#132), so each category the app knows for group expenses has its own picture
-- (groups.KnownExpenseCategory: `groceries` `shopping-cart`, `electricity` `zap`, ...), and people
-- can pick them for categories of their own too. The check stays the API's CategoryIcon list, so
-- the database never holds an icon the app cannot draw (V11).
ALTER TABLE category_icons
    DROP CONSTRAINT category_icons_icon_check,
    ADD CONSTRAINT category_icons_icon_check CHECK (icon IN (
        'house', 'utensils', 'tram-front', 'receipt', 'shopping-bag', 'ticket', 'heart', 'tag',
        'banknote', 'rotate-ccw', 'gift', 'car', 'fuel', 'plane', 'coffee', 'shirt', 'smartphone',
        'graduation-cap', 'baby', 'paw-print', 'dumbbell', 'wrench', 'piggy-bank', 'briefcase',
        'shopping-cart', 'utensils-crossed', 'key-round', 'building', 'zap', 'droplet', 'flame',
        'repeat', 'shield', 'pill', 'sparkles', 'landmark'));
