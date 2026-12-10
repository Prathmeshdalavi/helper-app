-- One line per table: rows and an md5 of every row's text in a fixed order. Two databases with the
-- same lines hold the same data. Read only.   psql -At -d <database> -f db-fingerprint.sql
SELECT format('SELECT %L || ''|'' || count(*) || ''|'' || md5(coalesce(string_agg(x::text, %L ORDER BY x::text), '''')) FROM %I x',
              table_name, chr(30), table_name)
  FROM information_schema.tables
 WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
 ORDER BY table_name
\gexec
