package com.codexleo.smartbank;

import java.util.Map;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

	/*
	 * MySQL 8.4 for tests.
	 *
	 * A fresh MySQL container spends most of its start-up writing and syncing its system
	 * tables to disk. On Docker Desktop for Windows that took about 2.5 minutes, longer than
	 * the 120-second default wait, so every attempt timed out. Two changes:
	 *  - The data directory lives in memory (tmpfs). Test data is thrown away anyway, so
	 *    nothing is lost, and the disk-bound initialisation becomes much faster.
	 *  - A 5-minute wait, as a safety margin for a slow first start.
	 */
	@Bean
	@ServiceConnection
	MySQLContainer mysqlContainer() {
		return new MySQLContainer(DockerImageName.parse("mysql:8.4"))
				.withTmpFs(Map.of("/var/lib/mysql", "rw"))
				.withStartupTimeoutSeconds(300);
	}

}
