package org.kiwiproject.test.junit.jupiter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.SQLException;

@DisplayName("PostgresLiquibaseTestcontainersExtension (Lifecycle)")
@Testcontainers(disabledWithoutDocker = true)
class PostgresLiquibaseTestcontainersExtensionLifecycleTest {

    private static final String CHANGELOG_PATH = "PostgresLiquibaseTestcontainersExtensionTest/test-migrations.xml";

    @Nested
    class WhenCalledForNestedContexts {

        @Test
        void shouldStartAndStopOnlyForTheContextThatStartedTheContainer() throws Exception {
            var extension = PostgresLiquibaseTestcontainersExtension.builder()
                    .changelogPath(CHANGELOG_PATH)
                    .build();
            var outer = mock(ExtensionContext.class);
            var nested = mock(ExtensionContext.class);

            extension.beforeAll(outer);
            var container = extension.getPostgresContainer();
            var dataSource = extension.getTestDataSource();
            try {
                extension.beforeAll(nested);
                assertAll(
                        () -> assertThat(extension.getPostgresContainer()).isSameAs(container),
                        () -> assertThat(extension.getTestDataSource()).isSameAs(dataSource)
                );

                extension.afterAll(nested);
                assertAll(
                        () -> assertThat(container.isRunning()).isTrue(),
                        () -> assertThat(dataSource.getConnection().isClosed()).isFalse()
                );
            } finally {
                extension.afterAll(outer);
            }

            assertAll(
                    () -> assertThat(container.isRunning()).isFalse(),
                    () -> assertThat(dataSource.getConnection().isClosed()).isTrue()
            );
        }

        @Test
        void shouldStartNewContainer_WhenUsedAgainAfterStopping() throws Exception {
            var extension = PostgresLiquibaseTestcontainersExtension.builder()
                    .changelogPath(CHANGELOG_PATH)
                    .build();
            var first = mock(ExtensionContext.class);
            var second = mock(ExtensionContext.class);

            extension.beforeAll(first);
            var firstContainer = extension.getPostgresContainer();
            extension.afterAll(first);

            extension.beforeAll(second);
            try {
                assertAll(
                        () -> assertThat(extension.getPostgresContainer()).isNotSameAs(firstContainer),
                        () -> assertThat(extension.getPostgresContainer().isRunning()).isTrue(),
                        () -> assertThat(extension.getTestDataSource().getConnection().isClosed()).isFalse()
                );
            } finally {
                extension.afterAll(second);
            }
        }
    }

    @Nested
    class WithNestedTestClasses {

        @RegisterExtension
        static final PostgresLiquibaseTestcontainersExtension POSTGRES =
                PostgresLiquibaseTestcontainersExtension.builder()
                        .changelogPath(CHANGELOG_PATH)
                        .build();

        private static PostgreSQLContainer container;

        @BeforeAll
        static void rememberContainer() {
            container = POSTGRES.getPostgresContainer();
        }

        @AfterAll
        static void shouldStillBeUsableAfterNestedClasses() throws SQLException {
            assertUsesSameContainer();
        }

        @Test
        void shouldHaveRunningContainer() throws SQLException {
            assertUsesSameContainer();
        }

        @Nested
        class First {
            @Test
            void shouldUseOuterContainer() throws SQLException {
                assertUsesSameContainer();
            }

            @Nested
            class Deeper {
                @Test
                void shouldUseOuterContainer() throws SQLException {
                    assertUsesSameContainer();
                }
            }
        }

        @Nested
        class Second {
            @Test
            void shouldUseOuterContainer() throws SQLException {
                assertUsesSameContainer();
            }
        }

        private static void assertUsesSameContainer() throws SQLException {
            assertAll(
                    () -> assertThat(POSTGRES.getPostgresContainer()).isSameAs(container),
                    () -> assertThat(container.isRunning()).isTrue(),
                    () -> assertThat(POSTGRES.getTestDataSource().getConnection().isClosed()).isFalse()
            );
        }
    }
}
