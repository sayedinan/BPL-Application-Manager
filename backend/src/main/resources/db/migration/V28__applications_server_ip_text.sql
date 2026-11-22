ALTER TABLE applications ALTER COLUMN server_ip TYPE text USING host(server_ip);
