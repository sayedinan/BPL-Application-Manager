ALTER TABLE application_health_latest ALTER COLUMN payload TYPE text USING payload::text;
ALTER TABLE audit_logs ALTER COLUMN detail TYPE text USING detail::text;
