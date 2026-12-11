CREATE TABLE campaigns (
    id text PRIMARY KEY,
    name text NOT NULL,
    budget_cents bigint NOT NULL CHECK (budget_cents >= 0),
    reserved_cents bigint NOT NULL DEFAULT 0 CHECK (reserved_cents >= 0),
    spent_cents bigint NOT NULL DEFAULT 0 CHECK (spent_cents >= 0),
    CHECK (reserved_cents <= budget_cents - spent_cents)
);

CREATE TABLE reservations (
    id text PRIMARY KEY CHECK (length(btrim(id)) > 0),
    campaign_id text NOT NULL REFERENCES campaigns(id),
    amount_cents bigint NOT NULL CHECK (amount_cents > 0),
    state text NOT NULL CHECK (state IN ('reserved','captured','released','declined')),
    decline_reason text,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK ((state = 'declined' AND decline_reason IS NOT NULL
           AND decline_reason = 'insufficient_budget')
        OR (state <> 'declined' AND decline_reason IS NULL))
);
CREATE INDEX reservations_campaign_idx ON reservations(campaign_id, id);
