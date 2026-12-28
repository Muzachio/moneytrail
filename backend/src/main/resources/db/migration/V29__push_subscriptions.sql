-- The devices people turned notifications on for (#143, ADR-0022). The table belongs to
-- `notifications`, which sends each notification to all of a person's devices.

-- One browser on one device: what its PushSubscription said when the person turned notifications on
-- there. The row goes when they turn them off, or when the push service answers that the device is no
-- longer there.
CREATE TABLE push_subscriptions (
    id         uuid        PRIMARY KEY DEFAULT uuidv7(),
    user_id    uuid        NOT NULL REFERENCES users (id),
    -- Where the browser's push service takes messages for the device. Unique: turning notifications on
    -- again updates the row, and when someone else signs in on the device it becomes theirs, so nobody
    -- gets another person's notifications.
    endpoint   text        NOT NULL UNIQUE CHECK (length(endpoint) <= 2048),
    -- What a message for the device is encrypted with (RFC 8291), in base64url as the browser gave it:
    -- its public key (65 bytes) and the secret it shares with the app (16 bytes).
    p256dh     text        NOT NULL CHECK (length(p256dh) = 87),
    auth       text        NOT NULL CHECK (length(auth) = 22),
    -- The language the app has on the device, for the text of its notifications.
    language   text        NOT NULL CHECK (language IN ('en', 'pt-PT')),
    created_at timestamptz NOT NULL DEFAULT now()
);

-- A person's devices, read for each notification.
CREATE INDEX push_subscriptions_user_id_idx ON push_subscriptions (user_id);
