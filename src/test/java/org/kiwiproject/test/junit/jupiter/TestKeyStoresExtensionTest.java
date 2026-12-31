package org.kiwiproject.test.junit.jupiter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.kiwiproject.security.KeyStoreType;
import org.kiwiproject.test.security.CertOptions;
import org.kiwiproject.test.security.CertificateTestHelpers;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

@DisplayName("TestKeyStoresExtension")
class TestKeyStoresExtensionTest {

    private static ExtensionContext newContext() {
        return mock(ExtensionContext.class, RETURNS_DEEP_STUBS);
    }

    private static CertOptions optionsFor(Path certDir) {
        return CertOptions.builder().certDir(certDir).build();
    }

    @Test
    void shouldCreateInMemoryJKSStores() throws IOException {
        var extension = TestKeyStoresExtension.inMemory();
        var context = newContext();

        extension.beforeAll(context);
        var keyStores = extension.getTestKeyStores();
        extension.afterAll(context);

        assertAll(
                () -> assertThat(keyStores.keyStorePath()).isNull(),
                () -> assertThat(keyStores.trustStorePath()).isNull(),
                () -> assertThat(keyStores.keyStore().getType()).isEqualTo(KeyStoreType.JKS.getValue()),
                () -> assertThat(keyStores.trustStore().getType()).isEqualTo(KeyStoreType.JKS.getValue())
        );
    }

    @Test
    void shouldBeInMemory_WhenBuilderDoesNotSpecifyLocation() throws IOException {
        var extension = TestKeyStoresExtension.builder().build();
        var context = newContext();

        extension.beforeAll(context);
        try {
            assertThat(extension.getTestKeyStores().keyStorePath()).isNull();
        } finally {
            extension.afterAll(context);
        }
    }

    @Test
    void shouldCreateStoresInTempDirectory_AndDeleteIt() throws IOException {
        var extension = TestKeyStoresExtension.onFileSystem();
        var context = newContext();

        extension.beforeAll(context);
        var keyStorePath = extension.getTestKeyStores().requiredKeyStorePath();
        var trustStorePath = extension.getTestKeyStores().requiredTrustStorePath();
        assertAll(
                () -> assertThat(keyStorePath).isRegularFile(),
                () -> assertThat(trustStorePath).isRegularFile()
        );

        extension.afterAll(context);

        assertThat(keyStorePath.getParent()).doesNotExist();
    }

    @Test
    void shouldDeleteOnlyStoreFiles_WhenCertDirIsSupplied(@TempDir Path certDir) throws IOException {
        var otherFile = Files.writeString(certDir.resolve("other.txt"), "keep me");
        var extension = TestKeyStoresExtension.builder().withOptions(optionsFor(certDir)).build();
        var context = newContext();

        extension.beforeAll(context);
        var keyStorePath = extension.getTestKeyStores().requiredKeyStorePath();
        var trustStorePath = extension.getTestKeyStores().requiredTrustStorePath();
        assertThat(keyStorePath).startsWith(certDir).isRegularFile();

        extension.afterAll(context);

        assertAll(
                () -> assertThat(keyStorePath).doesNotExist(),
                () -> assertThat(trustStorePath).doesNotExist(),
                () -> assertThat(otherFile).exists()
        );
    }

    @Test
    void shouldDeleteOnlyFilesItWrote_WhenCreationFails(@TempDir Path certDir) throws IOException {
        var options = optionsFor(certDir);
        var existing = Files.writeString(certDir.resolve(options.trustStoreFileName()), "not ours");
        var extension = TestKeyStoresExtension.builder().withOptions(options).build();
        var context = newContext();

        assertThatThrownBy(() -> extension.beforeAll(context))
                .isInstanceOf(UncheckedIOException.class);
        extension.afterAll(context);

        assertAll(
                () -> assertThat(certDir.resolve(options.keyStoreFileName())).doesNotExist(),
                () -> assertThat(existing).hasContent("not ours")
        );
    }

    @Test
    void shouldDeleteTempDirectory_WhenCreationThrowsError() {
        var extension = TestKeyStoresExtension.onFileSystem();
        var context = newContext();
        var tempDirectory = new AtomicReference<Path>();

        try (var helpers = mockStatic(CertificateTestHelpers.class)) {
            helpers.when(() -> CertificateTestHelpers.createKeyAndTrustStores(any(CertOptions.class)))
                    .thenAnswer(invocation -> {
                        CertOptions options = invocation.getArgument(0);
                        tempDirectory.set(options.certDir());
                        throw new NoClassDefFoundError("oops");
                    });

            assertThatThrownBy(() -> extension.beforeAll(context))
                    .isInstanceOf(NoClassDefFoundError.class);
        }

        assertThat(tempDirectory.get()).isNotNull().doesNotExist();
    }

    @Test
    void shouldContinueDeleting_WhenOneDeleteFails(@TempDir Path certDir) throws IOException {
        var extension = TestKeyStoresExtension.builder().withOptions(optionsFor(certDir)).build();
        var context = newContext();

        extension.beforeAll(context);
        var keyStorePath = extension.getTestKeyStores().requiredKeyStorePath();
        var trustStorePath = extension.getTestKeyStores().requiredTrustStorePath();

        // A directory that is not empty cannot be deleted
        Files.delete(keyStorePath);
        Files.createDirectory(keyStorePath);
        Files.writeString(keyStorePath.resolve("file.txt"), "content");

        assertThatCode(() -> extension.afterAll(context)).doesNotThrowAnyException();

        assertThat(trustStorePath).doesNotExist();
    }

    @Test
    void shouldNotDeleteExistingDanglingSymlink_WhenCreationFails(@TempDir Path certDir) throws IOException {
        var options = optionsFor(certDir);
        var link = Files.createSymbolicLink(
                certDir.resolve(options.keyStoreFileName()), certDir.resolve("missing"));
        var extension = TestKeyStoresExtension.builder().withOptions(options).build();
        var context = newContext();

        assertThatThrownBy(() -> extension.beforeAll(context))
                .isInstanceOf(UncheckedIOException.class);

        assertThat(link).isSymbolicLink();
    }

    @Test
    void shouldDeleteTempDirectory_WhenStoreFileNameIsInvalid() throws IOException {
        var options = CertOptions.builder().keyStoreFileName("bad\0name").build();
        var extension = TestKeyStoresExtension.builder().onFileSystem().withOptions(options).build();
        var context = newContext();
        var before = tempStoreDirectories();

        assertThatThrownBy(() -> extension.beforeAll(context))
                .isInstanceOf(InvalidPathException.class);

        assertThat(tempStoreDirectories()).isSubsetOf(before);
    }

    private static List<Path> tempStoreDirectories() throws IOException {
        try (var paths = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
            return paths.filter(path -> path.getFileName().toString().startsWith("test-key-stores-"))
                    .toList();
        }
    }

    @Test
    void shouldNotThrow_WhenTempDirectoryIsAlreadyDeleted() throws IOException {
        var extension = TestKeyStoresExtension.onFileSystem();
        var context = newContext();

        extension.beforeAll(context);
        var keyStorePath = extension.getTestKeyStores().requiredKeyStorePath();
        Files.delete(keyStorePath);
        Files.delete(extension.getTestKeyStores().requiredTrustStorePath());
        Files.delete(keyStorePath.getParent());

        assertThatCode(() -> extension.afterAll(context)).doesNotThrowAnyException();
    }

    @Test
    void shouldOnlyRemoveStoresForTheContextThatCreatedThem() throws IOException {
        var extension = TestKeyStoresExtension.onFileSystem();
        var owner = newContext();
        var other = newContext();

        extension.beforeAll(owner);
        var keyStores = extension.getTestKeyStores();
        try {
            extension.beforeAll(other);
            extension.afterAll(other);
            assertAll(
                    () -> assertThat(extension.getTestKeyStores()).isSameAs(keyStores),
                    () -> assertThat(keyStores.requiredKeyStorePath()).exists()
            );
        } finally {
            extension.afterAll(owner);
        }
    }

    @Test
    void shouldCreateNewStores_WhenUsedAgainAfterFinishing(@TempDir Path certDir) throws IOException {
        var extension = TestKeyStoresExtension.builder().withOptions(optionsFor(certDir)).build();
        var first = newContext();
        var second = newContext();

        extension.beforeAll(first);
        var firstKeyStores = extension.getTestKeyStores();
        extension.afterAll(first);

        extension.beforeAll(second);
        try {
            assertThat(extension.getTestKeyStores()).isNotSameAs(firstKeyStores);
        } finally {
            extension.afterAll(second);
        }
    }

    @Test
    void shouldThrow_WhenStoresAreNotAvailable() throws IOException {
        var extension = TestKeyStoresExtension.inMemory();
        assertThatIllegalStateException().isThrownBy(extension::getTestKeyStores);

        var context = newContext();
        extension.beforeAll(context);
        extension.afterAll(context);

        assertThatIllegalStateException().isThrownBy(extension::getTestKeyStores);
    }

    @Test
    void shouldNotAllowInMemory_WithCertDir(@TempDir Path certDir) {
        var builder = TestKeyStoresExtension.builder()
                .inMemory()
                .withOptions(optionsFor(certDir));

        assertThatIllegalStateException()
                .isThrownBy(builder::build)
                .withMessage("inMemory cannot be used with options that have a certDir");
    }

    @Test
    void shouldNotAllowNullOptions() {
        var builder = TestKeyStoresExtension.builder();

        assertThatIllegalArgumentException().isThrownBy(() -> builder.withOptions(null));
    }

    @Nested
    class RegisteredInNestedClass {

        @RegisterExtension
        static final TestKeyStoresExtension KEY_STORES = TestKeyStoresExtension.onFileSystem();

        @Test
        void shouldHaveStores() {
            assertThat(KEY_STORES.getTestKeyStores().requiredKeyStorePath()).exists();
        }

        @Nested
        class Deeper {
            @Test
            void shouldShareStores() {
                assertThat(KEY_STORES.getTestKeyStores().requiredKeyStorePath()).exists();
            }
        }
    }
}
