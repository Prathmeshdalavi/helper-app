-- Runs after every Flyway migrate. It creates the spatial indexes only when a database administrator
-- has installed PostGIS in this database; without it nothing happens and the application computes
-- coverage itself. Safe to repeat. The application never installs the extension.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'postgis') THEN
        EXECUTE 'CREATE INDEX IF NOT EXISTS ix_zone_centre_spatial ON service_zones '
             || 'USING gist (((ST_SetSRID(ST_MakePoint(longitude, latitude), 4326))::geography))';
        EXECUTE 'CREATE INDEX IF NOT EXISTS ix_zone_boundary_spatial ON service_zones '
             || 'USING gist (((ST_SetSRID(ST_GeomFromGeoJSON(boundary_geojson), 4326))::geography)) '
             || 'WHERE boundary_geojson IS NOT NULL';
    END IF;
END $$;
