package com.helper_backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import javax.sql.DataSource;

/**
 * A database stopped at any earlier version must reach exactly the schema a new installation gets.
 * Each starting point is rebuilt in its own throwaway schema of the test database.
 */
class MigrationUpgradeTest extends IntegrationTestSupport {

	private static final String SHAPE = """
			select string_agg(item, E'\\n' order by item) from (
			  select 'column ' || table_name || '.' || column_name || ' ' || data_type || ' ' || is_nullable as item
			    from information_schema.columns where table_schema = ? and table_name <> 'flyway_schema_history'
			  union all
			  select 'constraint ' || r.relname || ' ' || c.conname || ' ' || c.convalidated
			    from pg_constraint c join pg_class r on r.oid = c.conrelid join pg_namespace n on n.oid = r.relnamespace
			   where n.nspname = ? and r.relname <> 'flyway_schema_history'
			  union all
			  select 'index ' || indexname from pg_indexes where schemaname = ? and tablename <> 'flyway_schema_history'
			  union all
			  select 'trigger ' || r.relname || ' ' || t.tgname from pg_trigger t join pg_class r on r.oid = t.tgrelid
			    join pg_namespace n on n.oid = r.relnamespace where n.nspname = ? and not t.tgisinternal
			) s""";

	@Autowired
	private DataSource dataSource;

	@Test
	void everyEarlierVersionUpgradesToTheSameSchema() {
		List<String> versions = jdbc.queryForList("select version from public.flyway_schema_history "
				+ "where version is not null and success order by installed_rank", String.class);
		String fresh = null;
		try {
			migrate("upgrade_fresh", null);
			fresh = shape("upgrade_fresh");
			assertThat(fresh).contains("index ix_refunds_booking", "trigger ledger_lines trg_ledger_balance");
			for (String from : versions.subList(0, versions.size() - 1)) {
				String schema = "upgrade_from_" + from;
				migrate(schema, from);
				migrate(schema, null);
				assertThat(shape(schema)).as("upgraded from V%s", from).isEqualTo(fresh);
				drop(schema);
			}
		} finally {
			drop("upgrade_fresh");
			versions.forEach(v -> drop("upgrade_from_" + v));
		}
	}

	private void migrate(String schema, String target) {
		var config = Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
				.locations("classpath:db/migration");
		if (target != null) {
			config.target(MigrationVersion.fromVersion(target));
		}
		config.load().migrate();
	}

	private String shape(String schema) {
		return jdbc.queryForObject(SHAPE, String.class, schema, schema, schema, schema);
	}

	private void drop(String schema) {
		jdbc.execute("drop schema if exists \"" + schema + "\" cascade");
	}
}
