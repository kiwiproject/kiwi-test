package org.kiwiproject.test.junit.jupiter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.Mockito.mock;

import com.mongodb.client.MongoClient;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.ArrayList;

@DisplayName("MongoServerExtension (Lifecycle)")
class MongoServerExtensionLifecycleTest {

    @Test
    void shouldStartAndStopOnlyForTheContextThatStartedTheServer() {
        var extension = new MongoServerExtension();
        var outer = mock(ExtensionContext.class);
        var nested = mock(ExtensionContext.class);

        extension.beforeAll(outer);
        var server = extension.getMongoServer();
        var client = extension.getMongoClient();
        try {
            extension.beforeAll(nested);
            extension.afterAll(nested);
            assertAll(
                    () -> assertThat(extension.getMongoServer()).isSameAs(server),
                    () -> assertThat(extension.getMongoClient()).isSameAs(client),
                    () -> assertThat(client.listDatabaseNames().into(new ArrayList<>())).isNotNull()
            );
        } finally {
            extension.afterAll(outer);
        }

        assertThatIllegalStateException().isThrownBy(() -> client.listDatabaseNames().first());
    }

    @Test
    void shouldStartNewServer_WhenUsedAgainAfterStopping() {
        var extension = new MongoServerExtension();
        var first = mock(ExtensionContext.class);
        var second = mock(ExtensionContext.class);

        extension.beforeAll(first);
        var firstServer = extension.getMongoServer();
        extension.afterAll(first);

        extension.beforeAll(second);
        try {
            assertAll(
                    () -> assertThat(extension.getMongoServer()).isNotSameAs(firstServer),
                    () -> assertThat(extension.getMongoClient().listDatabaseNames()
                            .into(new ArrayList<>())).isNotNull()
            );
        } finally {
            extension.afterAll(second);
        }
    }

    @Nested
    class WithNestedTestClasses {

        @RegisterExtension
        static final MongoServerExtension MONGO = new MongoServerExtension();

        private static MongoClient client;

        @BeforeAll
        static void rememberClient() {
            client = MONGO.getMongoClient();
        }

        @AfterAll
        static void shouldStillBeUsableAfterNestedClasses() {
            assertUsesSameClient();
        }

        @Test
        void shouldUseClient() {
            assertUsesSameClient();
        }

        @Nested
        class First {
            @Test
            void shouldUseOuterClient() {
                assertUsesSameClient();
            }

            @Test
            void shouldStartWithEmptyDatabase() {
                assertEmptyThenInsert();
            }
        }

        @Nested
        class Second {
            @Test
            void shouldUseOuterClient() {
                assertUsesSameClient();
            }

            @Test
            void shouldStartWithEmptyDatabase() {
                assertEmptyThenInsert();
            }
        }

        /**
         * Called from more than one nested class, so whichever runs second fails if the database was not dropped.
         */
        private static void assertEmptyThenInsert() {
            var collection = MONGO.getTestDatabase().getCollection("things");
            assertThat(collection.countDocuments()).isZero();
            collection.insertOne(new Document("name", "thing"));
        }

        private static void assertUsesSameClient() {
            assertAll(
                    () -> assertThat(MONGO.getMongoClient()).isSameAs(client),
                    () -> assertThat(client.listDatabaseNames().into(new ArrayList<>())).isNotNull()
            );
        }
    }
}
