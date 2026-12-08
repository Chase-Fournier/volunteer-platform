BEGIN;

DO $$
DECLARE
	same_id integer;
	same_account integer;
BEGIN
	SELECT count(*) INTO same_id FROM (SELECT id FROM volunteer_accounts GROUP BY id HAVING count(*) > 1) d;
	SELECT count(*) INTO same_account FROM (SELECT provider, external_id FROM volunteer_accounts GROUP BY 1, 2 HAVING count(*) > 1) d;
	IF same_id > 0 OR same_account > 0 THEN
		RAISE EXCEPTION 'volunteer_accounts has % repeated ids and % accounts linked more than once: resolve them first (query below)', same_id, same_account;
	END IF;
END $$;

DO $$
BEGIN
	IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = 'volunteer_accounts'::regclass AND contype = 'p') THEN
		ALTER TABLE volunteer_accounts ADD CONSTRAINT volunteer_accounts_pkey PRIMARY KEY (id);
	END IF;
	IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'volunteer_accounts_provider_external_id_key') THEN
		ALTER TABLE volunteer_accounts ADD CONSTRAINT volunteer_accounts_provider_external_id_key UNIQUE (provider, external_id);
	END IF;
END $$;

CREATE OR REPLACE FUNCTION set_updated_at() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
	NEW.updated_at = now();
	RETURN NEW;
END $$;
DO $$
DECLARE
	t text;
BEGIN
	FOR t IN SELECT c.table_name FROM information_schema.columns c
		JOIN information_schema.tables tb ON tb.table_schema = c.table_schema AND tb.table_name = c.table_name AND tb.table_type = 'BASE TABLE'
		WHERE c.table_schema = 'public' AND c.column_name = 'updated_at'
	LOOP
		IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgrelid = format('public.%I', t)::regclass AND NOT tgisinternal
			AND pg_get_triggerdef(oid) ILIKE '%BEFORE UPDATE%' AND pg_get_triggerdef(oid) ILIKE '%updated_at%') THEN
			EXECUTE format('CREATE TRIGGER %I BEFORE UPDATE ON public.%I FOR EACH ROW EXECUTE FUNCTION set_updated_at()', t || '_updated_at', t);
		END IF;
	END LOOP;
END $$;

COMMIT;

BEGIN;

ALTER TABLE projects DROP CONSTRAINT IF EXISTS status_valid;
ALTER TABLE projects ADD CONSTRAINT status_valid
	CHECK (status IN ('draft', 'approved', 'active', 'inactive', 'suspended', 'completed')) NOT VALID;

ALTER TABLE leadership_assignments ADD COLUMN IF NOT EXISTS volunteer_id uuid;
ALTER TABLE leadership_assignments ADD COLUMN IF NOT EXISTS chapter_id uuid;
DO $$
BEGIN
	IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'leadership_assignments_volunteer_fkey') THEN
		ALTER TABLE leadership_assignments ADD CONSTRAINT leadership_assignments_volunteer_fkey FOREIGN KEY (volunteer_id) REFERENCES volunteers (id);
	END IF;
	IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'leadership_assignments_chapter_fkey') THEN
		ALTER TABLE leadership_assignments ADD CONSTRAINT leadership_assignments_chapter_fkey FOREIGN KEY (chapter_id) REFERENCES chapters (id);
	END IF;
END $$;

INSERT INTO leadership_roles (name) SELECT 'Chapter lead' WHERE NOT EXISTS (SELECT 1 FROM leadership_roles WHERE name = 'Chapter lead');
INSERT INTO leadership_roles (name) SELECT 'Co-lead' WHERE NOT EXISTS (SELECT 1 FROM leadership_roles WHERE name = 'Co-lead');

COMMIT;
