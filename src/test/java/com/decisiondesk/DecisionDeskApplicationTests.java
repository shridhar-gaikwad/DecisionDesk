package com.decisiondesk;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import com.decisiondesk.config.DecisionDeskProperties;

/**
 * Starts the whole application against a real PostgreSQL + pgvector container.
 * Skipped (not failed) on machines without Docker.
 */
@SpringBootTest(properties = {
        "decisiondesk.security.jwt-secret=dGVzdC1vbmx5LWp3dC1zZWNyZXQtbm90LWZvci1wcm9kdWN0aW9uLTEyMzQ1Ng==",
        "decisiondesk.assistant.token-encryption-key=dGVzdC1vbmx5LWFzc2lzdGFudC10b2tlbi1rZXktMzI=",
        "decisiondesk.security.bcrypt-strength=4"
})
@Testcontainers(disabledWithoutDocker = true)
class DecisionDeskApplicationTests {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"));

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DecisionDeskProperties properties;

    @Test
    void contextLoads() {
        assertThat(properties.embedding().dimensions()).isEqualTo(768);
    }

    @Test
    void pgvectorWorks() {
        jdbc.sql("CREATE EXTENSION IF NOT EXISTS vector").update();
        Double distance = jdbc.sql("SELECT '[1,0,0]'::vector <=> '[0,1,0]'::vector")
                .query(Double.class)
                .single();
        assertThat(distance).isEqualTo(1.0);
    }
}
