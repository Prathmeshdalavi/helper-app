-- INFRASTRUCTURE check only: proves that a PostGIS-enabled server answers spatial queries.
-- The application does not use PostGIS; it computes distances in Java and SQL.
-- Run in a throwaway database.
CREATE EXTENSION IF NOT EXISTS postgis;

DO $$
DECLARE
    metres double precision;
BEGIN
    -- Two points in the service region, about 34 km apart.
    metres := ST_Distance(ST_SetSRID(ST_MakePoint(72.8355, 18.9398), 4326)::geography,
                          ST_SetSRID(ST_MakePoint(72.9781, 19.2183), 4326)::geography);
    ASSERT metres BETWEEN 33500 AND 35500, format('ST_Distance returned %s m', metres);

    ASSERT ST_DWithin('POINT(72.8355 18.9398)'::geography, 'POINT(72.8365 18.9398)'::geography, 200),
        'ST_DWithin missed a point about 105 m away';
    ASSERT NOT ST_DWithin('POINT(72.8355 18.9398)'::geography, 'POINT(72.9781 19.2183)'::geography, 200),
        'ST_DWithin accepted a point about 34 km away';
    ASSERT ST_Contains('POLYGON((72 18, 74 18, 74 20, 72 20, 72 18))'::geometry, 'POINT(72.8 19)'::geometry),
        'ST_Contains failed';
END $$;

CREATE TABLE places (id int PRIMARY KEY, spot geography(Point, 4326) NOT NULL);
CREATE INDEX ix_places_at ON places USING gist (spot);
INSERT INTO places VALUES (1, 'POINT(72.8355 18.9398)'), (2, 'POINT(72.9781 19.2183)');

DO $$
BEGIN
    ASSERT (SELECT id FROM places ORDER BY spot <-> 'POINT(72.97 19.21)'::geography LIMIT 1) = 2,
        'nearest-neighbour search on the GiST index returned the wrong row';
END $$;
