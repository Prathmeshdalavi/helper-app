package com.helper_backend.common.persistence;

import java.sql.Array;
import java.sql.Date;
import java.sql.SQLException;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.util.Money;

/**
 * Thin parameterised-SQL helper. Values are always bound, never concatenated.
 * Result rows are made JSON friendly: timestamps become Instants, SQL arrays become lists, and a
 * column alias ending in "Paise" is returned in rupees under the name without that suffix.
 */
@Component
public class Db {

	private final JdbcClient jdbc;

	public Db(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	private JdbcClient.StatementSpec spec(String sql, Object... args) {
		Object[] bound = Arrays.stream(args).map(Db::bind).toArray();
		return jdbc.sql(sql).params(Arrays.asList(bound));
	}

	private static Object bind(Object v) {
		if (v instanceof Instant i) {
			return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
		}
		if (v instanceof Enum<?> e) {
			return e.name();
		}
		return v;
	}

	public int update(String sql, Object... args) {
		return spec(sql, args).update();
	}

	/** Raw rows, column labels untouched: for service logic. */
	public List<Row> rows(String sql, Object... args) {
		return spec(sql, args).query().listOfRows().stream().map(Row::new).toList();
	}

	public Optional<Row> find(String sql, Object... args) {
		return rows(sql, args).stream().findFirst();
	}

	public Row require(String what, String sql, Object... args) {
		return find(sql, args)
				.orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, what + " not found"));
	}

	public long count(String sql, Object... args) {
		return spec(sql, args).query(Long.class).single();
	}

	/** JSON-ready rows: use quoted camelCase aliases in the SQL. */
	public List<Map<String, Object>> json(String sql, Object... args) {
		return rows(sql, args).stream().map(Row::toJson).toList();
	}

	public record Row(Map<String, Object> raw) {

		public Object get(String column) {
			return convert(raw.get(column));
		}

		public String str(String column) {
			return (String) raw.get(column);
		}

		public int num(String column) {
			Object v = raw.get(column);
			return v == null ? 0 : ((Number) v).intValue();
		}

		public Integer numOrNull(String column) {
			Object v = raw.get(column);
			return v == null ? null : ((Number) v).intValue();
		}

		public long lng(String column) {
			Object v = raw.get(column);
			return v == null ? 0 : ((Number) v).longValue();
		}

		public Double dbl(String column) {
			Object v = raw.get(column);
			return v == null ? null : ((Number) v).doubleValue();
		}

		public boolean bool(String column) {
			return Boolean.TRUE.equals(raw.get(column));
		}

		public java.util.UUID uuid(String column) {
			return (java.util.UUID) raw.get(column);
		}

		public Instant time(String column) {
			return (Instant) get(column);
		}

		public java.time.LocalDate date(String column) {
			return (java.time.LocalDate) get(column);
		}

		@SuppressWarnings("unchecked")
		public List<String> list(String column) {
			Object v = get(column);
			return v == null ? List.of() : (List<String>) v;
		}

		public Map<String, Object> toJson() {
			Map<String, Object> out = new LinkedHashMap<>();
			raw.forEach((k, v) -> {
				if (k.endsWith("Paise")) {
					out.put(k.substring(0, k.length() - 5),
							v == null ? null : Money.rupees(((Number) v).longValue()));
				} else {
					out.put(k, convert(v));
				}
			});
			return out;
		}

		private static Object convert(Object v) {
			if (v instanceof Timestamp t) {
				return t.toInstant();
			}
			if (v instanceof OffsetDateTime o) {
				return o.toInstant();
			}
			if (v instanceof Date d) {
				return d.toLocalDate();
			}
			if (v instanceof Time t) {
				return t.toLocalTime();
			}
			if (v instanceof Array a) {
				try {
					return List.of((Object[]) a.getArray());
				} catch (SQLException e) {
					throw new IllegalStateException("Cannot read SQL array", e);
				}
			}
			return v;
		}
	}
}
