DO $$
BEGIN
	IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'portal_sync') THEN
		CREATE ROLE portal_sync LOGIN PASSWORD 'change-me';
	END IF;
END $$;

GRANT USAGE ON SCHEMA public TO portal_sync;
GRANT SELECT ON ALL TABLES IN SCHEMA public TO portal_sync;

GRANT INSERT, UPDATE ON volunteers, academic_profiles, volunteer_accounts TO portal_sync;

GRANT INSERT, UPDATE ON projects, project_engagements, project_assignments, partners, chapter_partners, leadership_assignments TO portal_sync;
