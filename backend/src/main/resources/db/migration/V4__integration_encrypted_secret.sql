ALTER TABLE integration_configs
    ADD COLUMN IF NOT EXISTS encrypted_api_key TEXT;
