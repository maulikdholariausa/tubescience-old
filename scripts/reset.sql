BEGIN;
DO $$
BEGIN
    IF current_database() <> 'budget' OR current_user <> 'budget' THEN
        RAISE EXCEPTION 'Reset requires the local budget database and role';
    END IF;
END
$$;
TRUNCATE TABLE reservations, campaigns;
INSERT INTO campaigns (id, name, budget_cents) VALUES
    ('camp-1', 'Coffee Launch', 1000),
    ('camp-2', 'Weekend Shoes', 2000),
    ('camp-3', 'Book Club', 500);
COMMIT;
