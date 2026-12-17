-- master.sql 적용 후 psql -v ON_ERROR_STOP=1 -f scripts/test-notification-outbox.sql
BEGIN;
DO $$
DECLARE
    part TEXT := gen_random_uuid()::text;
BEGIN
    INSERT INTO stocks (warehouse_code, sku, current_stock, reserved_stock, safety_stock)
    VALUES ('WH-HQ-001', part, 12, 0, 10);
    UPDATE stocks SET current_stock = 10, reserved_stock = 2 WHERE sku = part;
    ASSERT NOT EXISTS (SELECT FROM notification_outbox WHERE source_id = 'WH-HQ-001/' || part);
    UPDATE stocks SET current_stock = 9 WHERE sku = part;
    UPDATE stocks SET current_stock = 8 WHERE sku = part;
    ASSERT (SELECT count(*) FROM notification_outbox WHERE source_id = 'WH-HQ-001/' || part) = 1;
    UPDATE stocks SET current_stock = 10 WHERE sku = part;
    UPDATE stocks SET current_stock = 9 WHERE sku = part;
    ASSERT (SELECT count(DISTINCT event_id) FROM notification_outbox
            WHERE source_id = 'WH-HQ-001/' || part AND event_type = 'STOCK_LOW') = 2;
END $$;
ROLLBACK;
