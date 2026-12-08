-- Runs after every Flyway migrate. It creates the spatial indexes only when a database administrator
-- has installed PostGIS in this database; without it nothing happens and the application computes
-- coverage itself. Safe to repeat. The application never installs the extension. It also does nothing
-- when the extension's functions are not on this schema's search path, or when the migration stopped
-- before this schema had the zone outline column (V14), instead of failing.
DO $$
BEGIN
    IF to_regprocedure('st_makepoint(double precision, double precision)') IS NOT NULL
       AND EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = current_schema()
                   AND table_name = 'service_zones' AND column_name = 'boundary_geojson') THEN
        EXECUTE 'CREATE INDEX IF NOT EXISTS ix_zone_centre_spatial ON service_zones '
             || 'USING gist (((ST_SetSRID(ST_MakePoint(longitude, latitude), 4326))::geography))';
        EXECUTE 'CREATE INDEX IF NOT EXISTS ix_zone_boundary_spatial ON service_zones '
             || 'USING gist (((ST_SetSRID(ST_GeomFromGeoJSON(boundary_geojson), 4326))::geography)) '
             || 'WHERE boundary_geojson IS NOT NULL';
    END IF;
END $$;
