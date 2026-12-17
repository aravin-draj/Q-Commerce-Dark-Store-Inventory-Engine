package io.github.aravin_draj.qcommerce.inventory_service;

import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.redisson.api.redisnode.RedisNodes;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

class InventoryServiceApplicationTests extends AbstractIntegrationTest {

	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private RedissonClient redissonClient;

	@Test
	void contextLoadsAndFlywayAppliedSchema() {
		assertThat(POSTGRES.isRunning()).isTrue();
		assertThat(REDIS.isRunning()).isTrue();
		assertThat(redissonClient.getRedisNodes(RedisNodes.SINGLE).pingAll()).isTrue();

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