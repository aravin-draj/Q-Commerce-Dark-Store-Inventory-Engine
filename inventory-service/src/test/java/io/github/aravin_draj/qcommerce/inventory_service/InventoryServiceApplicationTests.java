package io.github.aravin_draj.qcommerce.inventory_service;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

class InventoryServiceApplicationTests extends AbstractIntegrationTest {

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Test
	void contextLoadsAndFlywayAppliedSchema() {
		assertThat(POSTGRES.isRunning()).isTrue();

		Integer flywayMigrations = jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM flyway_schema_history WHERE success = true",
				Integer.class
		);
		assertThat(flywayMigrations).isGreaterThanOrEqualTo(1);

		Integer tableCount = jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = 'public' AND table_type = 'BASE TABLE'",
				Integer.class
		);
		// 6 domain tables + flyway_schema_history = 7 tables
		assertThat(tableCount).isEqualTo(7);
	}
}