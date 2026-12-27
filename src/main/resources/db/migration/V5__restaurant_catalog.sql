-- V5: Restaurant & menu catalog (additive & idempotent)
CREATE TABLE IF NOT EXISTS restaurants (
    id UUID PRIMARY KEY,
    owner_user_id UUID,
    name VARCHAR(160) NOT NULL,
    cuisine VARCHAR(100) NOT NULL,
    description VARCHAR(500),
    address VARCHAR(300) NOT NULL,
    latitude DOUBLE PRECISION NOT NULL,
    longitude DOUBLE PRECISION NOT NULL,
    is_open BOOLEAN NOT NULL DEFAULT true,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_restaurants_open ON restaurants (is_open);

CREATE TABLE IF NOT EXISTS menu_items (
    id UUID PRIMARY KEY,
    restaurant_id UUID NOT NULL REFERENCES restaurants(id),
    name VARCHAR(160) NOT NULL,
    description VARCHAR(500),
    category VARCHAR(80) NOT NULL,
    price NUMERIC(12,2) NOT NULL CHECK (price > 0),
    available BOOLEAN NOT NULL DEFAULT true,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_menu_items_restaurant ON menu_items (restaurant_id);

-- Idempotent seed restaurants and menus for live catalog discovery
INSERT INTO restaurants (id, owner_user_id, name, cuisine, description, address, latitude, longitude, is_open)
VALUES
    ('a1000000-0000-4000-8000-000000000001', NULL, 'Monochrome Kitchen', 'North Indian', 'Slow-cooked curries, tandoori flatbreads, and homestyle bowls.', 'Sector 62, Noida', 28.6279, 77.3649, true),
    ('a1000000-0000-4000-8000-000000000002', NULL, 'Noir Woodfire Pizza', 'Italian', 'Sourdough Neapolitan pies baked to order with San Marzano sauce.', 'Sector 18, Noida', 28.5708, 77.3261, true),
    ('a1000000-0000-4000-8000-000000000003', NULL, 'Kuro Ramen Bar', 'Japanese', 'Rich 18-hour broths, handmade noodles, and crisp gyoza.', 'Indirapuram, Ghaziabad', 28.6368, 77.3698, true)
ON CONFLICT (id) DO NOTHING;

INSERT INTO menu_items (id, restaurant_id, name, description, category, price, available)
VALUES
    ('b1000000-0000-4000-8000-000000000001', 'a1000000-0000-4000-8000-000000000001', 'Dal Makhani Bowl', 'Creamy black lentils simmered overnight with steamed basmati rice.', 'Mains', 280.00, true),
    ('b1000000-0000-4000-8000-000000000002', 'a1000000-0000-4000-8000-000000000001', 'Paneer Tikka Roll', 'Char-grilled cottage cheese wrapped in flaky paratha with mint chutney.', 'Wraps', 220.00, true),
    ('b1000000-0000-4000-8000-000000000003', 'a1000000-0000-4000-8000-000000000001', 'Garlic Naan (2 pcs)', 'Hand-stretched tandoor flatbread brushed with roasted garlic butter.', 'Sides', 110.00, true),
    ('b1000000-0000-4000-8000-000000000004', 'a1000000-0000-4000-8000-000000000001', 'Masala Chaas', 'Chilled spiced buttermilk with toasted cumin and fresh coriander.', 'Drinks', 80.00, true),

    ('b1000000-0000-4000-8000-000000000005', 'a1000000-0000-4000-8000-000000000002', 'Margherita Classica', 'Crushed tomato, fresh mozzarella, basil leaves, extra virgin olive oil.', 'Pizzas', 399.00, true),
    ('b1000000-0000-4000-8000-000000000006', 'a1000000-0000-4000-8000-000000000002', 'Truffle Mushroom Pie', 'Roasted cremini mushrooms, thyme, aged parmesan, truffle drizzle.', 'Pizzas', 520.00, true),
    ('b1000000-0000-4000-8000-000000000007', 'a1000000-0000-4000-8000-000000000002', 'Charred Garlic Knots', 'Soft sourdough knots tossed in herb oil and sea salt.', 'Sides', 180.00, true),
    ('b1000000-0000-4000-8000-000000000008', 'a1000000-0000-4000-8000-000000000002', 'Tiramisu Cup', 'Espresso-soaked savoiardi layered with whipped mascarpone.', 'Desserts', 240.00, true),

    ('b1000000-0000-4000-8000-000000000009', 'a1000000-0000-4000-8000-000000000003', 'Black Garlic Ramen', 'Rich broth, wavy ramen noodles, bamboo shoots, soft-boiled egg.', 'Ramen', 460.00, true),
    ('b1000000-0000-4000-8000-000000000010', 'a1000000-0000-4000-8000-000000000003', 'Spicy Miso Ramen', 'Fermented red miso broth, chili oil, charred corn, scallions.', 'Ramen', 440.00, true),
    ('b1000000-0000-4000-8000-000000000011', 'a1000000-0000-4000-8000-000000000003', 'Pan-Seared Gyoza (6 pcs)', 'Crisp vegetable dumplings served with citrus soy dipping sauce.', 'Starters', 260.00, true),
    ('b1000000-0000-4000-8000-000000000012', 'a1000000-0000-4000-8000-000000000003', 'Iced Matcha Latte', 'Ceremonial matcha whisked over chilled oat milk.', 'Drinks', 210.00, true)
ON CONFLICT (id) DO NOTHING;
