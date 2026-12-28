package org.kiwiproject.test.junit.jupiter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

@DisplayName("H2 extensions (Lifecycle)")
class H2ExtensionsLifecycleTest {

    private static final String MIGRATIONS = "H2LiquibaseExtensionTest/test-migrations.xml";

    private static ExtensionContext newContext() {
        return mock(ExtensionContext.class, RETURNS_DEEP_STUBS);
    }

    private static List<String> tableNames(H2LiquibaseExtension extension) throws SQLException {
        try (var connection = extension.getDataSource().getConnection();
             var resultSet = connection.getMetaData().getTables(null, "PUBLIC", "%", null)) {
            var names = new ArrayList<String>();
            while (resultSet.next()) {
                names.add(resultSet.getString("TABLE_NAME"));
            }
            return names;
        }
    }

    @Test
    void shouldSetUpNewDatabase_WhenUsedAgainAfterFinishing() throws Exception {
        var extension = new H2LiquibaseExtension(MIGRATIONS);
        var first = newContext();
        var second = newContext();

        extension.beforeAll(first);
        var firstDirectory = extension.getDirectory();
        var firstTables = tableNames(extension);
        extension.afterAll(first);

        extension.beforeAll(second);
        try {
            var secondTables = tableNames(extension);
            assertAll(
                    () -> assertThat(extension.getDirectory()).isNotEqualTo(firstDirectory),
                    () -> assertThat(secondTables).isNotEmpty().isEqualTo(firstTables)
            );
        } finally {
            extension.afterAll(second);
        }

        assertThat(firstDirectory).doesNotExist();
    }

    @Test
    void shouldOnlyDeleteDatabaseForTheContextThatCreatedIt() throws Exception {
        var extension = new H2FileBasedDatabaseExtension();
        var owner = newContext();
        var other = newContext();

        extension.beforeAll(owner);
        var directory = extension.getDirectory();
        try {
            extension.beforeAll(other);
            extension.afterAll(other);
            assertAll(
                    () -> assertThat(extension.getDirectory()).isEqualTo(directory),
                    () -> assertThat(directory).exists()
            );
        } finally {
            extension.afterAll(owner);
        }

        assertThat(directory).doesNotExist();
    }

    @Nested
    class RegisteredInNestedClass {

        @RegisterExtension
        static final H2LiquibaseExtension DATABASE = new H2LiquibaseExtension(MIGRATIONS);

        @Test
        void shouldHaveDatabase() {
            assertThat(DATABASE.getDirectory()).exists();
        }

        @Nested
        class Deeper {
            @Test
            void shouldShareDatabase() throws SQLException {
                assertThat(tableNames(DATABASE)).isNotEmpty();
            }
        }
    }
}
