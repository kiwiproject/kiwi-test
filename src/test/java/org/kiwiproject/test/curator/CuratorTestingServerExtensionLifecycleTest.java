package org.kiwiproject.test.curator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.Mockito.mock;

import org.apache.curator.framework.CuratorFramework;
import org.apache.curator.framework.imps.CuratorFrameworkState;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.RegisterExtension;

@DisplayName("CuratorTestingServerExtension (Lifecycle)")
class CuratorTestingServerExtensionLifecycleTest {

    @Test
    void shouldStartAndStopOnlyForTheContextThatStartedTheServer() throws Exception {
        var extension = new CuratorTestingServerExtension();
        var outer = mock(ExtensionContext.class);
        var nested = mock(ExtensionContext.class);

        extension.beforeAll(outer);
        var client = extension.getClient();
        try {
            extension.beforeAll(nested);
            extension.afterAll(nested);
            assertAll(
                    () -> assertThat(extension.getClient()).isSameAs(client),
                    () -> assertThat(client.getState()).isEqualTo(CuratorFrameworkState.STARTED)
            );
        } finally {
            extension.afterAll(outer);
        }

        assertThat(client.getState()).isEqualTo(CuratorFrameworkState.STOPPED);
    }

    @Test
    void shouldStartAgain_WhenUsedAfterStopping() throws Exception {
        var extension = new CuratorTestingServerExtension();
        var first = mock(ExtensionContext.class);
        var second = mock(ExtensionContext.class);

        extension.beforeAll(first);
        var firstClient = extension.getClient();
        extension.afterAll(first);

        extension.beforeAll(second);
        try {
            assertAll(
                    () -> assertThat(extension.getClient()).isNotSameAs(firstClient),
                    () -> assertThat(extension.getClient().getState()).isEqualTo(CuratorFrameworkState.STARTED)
            );
        } finally {
            extension.afterAll(second);
        }
    }

    @Test
    void shouldNotStartClientAgain_WhenCallerAlreadyStartedIt() throws Exception {
        var extension = CuratorTestingServerExtension.newStartingImmediately();
        var context = mock(ExtensionContext.class);
        var client = extension.getClient();
        client.start();

        try {
            // A Curator client cannot be started twice, so this throws if the extension tries
            extension.beforeAll(context);
            assertAll(
                    () -> assertThat(extension.getClient()).isSameAs(client),
                    () -> assertThat(client.getState()).isEqualTo(CuratorFrameworkState.STARTED)
            );
        } finally {
            extension.afterAll(context);
        }

        assertThat(client.getState()).isEqualTo(CuratorFrameworkState.STOPPED);
    }

    @Nested
    class WithNestedTestClasses {

        @RegisterExtension
        static final CuratorTestingServerExtension ZK = new CuratorTestingServerExtension();

        private static CuratorFramework client;

        @BeforeAll
        static void rememberClient() {
            client = ZK.getClient();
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
        }

        @Nested
        class Second {
            @Test
            void shouldUseOuterClient() {
                assertUsesSameClient();
            }
        }

        private static void assertUsesSameClient() {
            assertAll(
                    () -> assertThat(ZK.getClient()).isSameAs(client),
                    () -> assertThat(client.getState()).isEqualTo(CuratorFrameworkState.STARTED)
            );
        }
    }
}
