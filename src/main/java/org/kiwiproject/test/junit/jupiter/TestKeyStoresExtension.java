package org.kiwiproject.test.junit.jupiter;

import static com.google.common.base.Preconditions.checkState;
import static java.util.Comparator.reverseOrder;
import static java.util.Objects.isNull;
import static java.util.Objects.nonNull;
import static org.kiwiproject.base.KiwiPreconditions.checkArgumentNotNull;
import static org.kiwiproject.test.junit.jupiter.JupiterHelpers.testClassNameOrNull;

import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.kiwiproject.test.security.CertOptions;
import org.kiwiproject.test.security.CertificateTestHelpers;
import org.kiwiproject.test.security.TestKeyStores;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * JUnit Jupiter extension that creates key and trust stores before all tests in a class, and removes any
 * files it created after all tests have executed. The stores are shared by all tests in the class, including
 * tests in {@code @Nested} classes.
 * <p>
 * Register the extension on a <em>static</em> field using {@code @RegisterExtension}:
 * <pre>
 * {@literal @}RegisterExtension
 *  static final TestKeyStoresExtension KEY_STORES = TestKeyStoresExtension.inMemory();
 *
 * {@literal @}Test
 *  void shouldDoSomethingWithTheKeyStores() {
 *      var testKeyStores = KEY_STORES.getTestKeyStores();
 *      // ...
 *  }
 * </pre>
 * <p>
 * Use the builder to customize the certificates and stores:
 * <pre>
 * {@literal @}RegisterExtension
 *  static final TestKeyStoresExtension KEY_STORES = TestKeyStoresExtension.builder()
 *          .onFileSystem()
 *          .withOptions(myOptions)
 *          .build();
 * </pre>
 * <p>
 * Where the stores are created:
 * <ul>
 *     <li>
 *         In memory when {@code inMemory} is used, or by default when the options have no {@code certDir}.
 *         No files are written.
 *     </li>
 *     <li>
 *         When {@code onFileSystem} is used and the options have no {@code certDir}, a temporary directory is
 *         created and then deleted after all tests.
 *     </li>
 *     <li>
 *         When the options have a {@code certDir}, the stores are written there. After all tests, only the two
 *         store files are deleted, and the directory is kept. The files must not exist before the tests run.
 *     </li>
 * </ul>
 * <p>
 * The stores are JKS unless the options specify otherwise.
 * <p>
 * Do not share one instance between test classes that run in parallel, e.g., via a static field in a base class.
 * The stores are removed when the class that created them finishes, even if another class is still using them.
 *
 * @implNote Like {@link CertificateTestHelpers}, this requires {@code netty-pkitesting} on the classpath.
 */
@Slf4j
public class TestKeyStoresExtension implements BeforeAllCallback, AfterAllCallback {

    /**
     * Shared by all instances, since different instances can be configured with the same {@code certDir}.
     */
    private static final Object CREATION_LOCK = new Object();

    private final boolean onFileSystem;
    private final CertOptions options;

    private TestKeyStores testKeyStores;

    /**
     * The temporary directory created by this extension, or {@code null} if it did not create one.
     */
    private Path tempDirectory;

    /**
     * The context whose {@code beforeAll} created the stores, or {@code null} if they have been removed or were
     * never created. JUnit also invokes the callbacks for nested classes, and those calls must do nothing.
     */
    private ExtensionContext owningContext;

    private TestKeyStoresExtension(boolean onFileSystem, CertOptions options) {
        this.onFileSystem = onFileSystem;
        this.options = options;
    }

    /**
     * Create an extension that provides in-memory key and trust stores using default options.
     *
     * @return a new extension
     */
    public static TestKeyStoresExtension inMemory() {
        return builder().inMemory().build();
    }

    /**
     * Create an extension that provides key and trust stores in a temporary directory using default options.
     *
     * @return a new extension
     */
    public static TestKeyStoresExtension onFileSystem() {
        return builder().onFileSystem().build();
    }

    /**
     * Create a builder to configure a new extension.
     *
     * @return a new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Get the key and trust stores.
     *
     * @return the test key stores
     * @throws IllegalStateException if the stores have not been created, or have been removed
     */
    public TestKeyStores getTestKeyStores() {
        checkState(nonNull(testKeyStores),
                "Key stores are not available. Is the extension registered on a static field?");
        return testKeyStores;
    }

    /**
     * Creates the key and trust stores, unless they already exist, e.g., when called for a nested test class.
     *
     * @param context extension context
     * @throws IOException if a temporary directory could not be created
     */
    // S5443: on POSIX file systems, createTempDirectory makes a directory that only the owner can access
    @SuppressWarnings("java:S5443")
    @Override
    public void beforeAll(@NonNull ExtensionContext context) throws IOException {
        if (nonNull(owningContext)) {
            LOG.trace("[{}] Key stores already exist (we are probably inside a @Nested test class) so not doing anything",
                    testClassNameOrNull(context));
            return;
        }

        var effectiveOptions = options;
        if (onFileSystem && isNull(options.certDir())) {
            tempDirectory = Files.createTempDirectory("test-key-stores-");
            effectiveOptions = options.toBuilder().certDir(tempDirectory).build();
        }

        createKeyStores(effectiveOptions);
        owningContext = context;
    }

    private void createKeyStores(CertOptions effectiveOptions) {
        // Locked so that another instance can't create the same files between the check and the creation
        synchronized (CREATION_LOCK) {
            // Only files that don't exist yet can be ours to delete if creation fails part of the way through
            var newFiles = new ArrayList<Path>();
            var created = false;
            try {
                // Don't follow links, since an existing link is not ours even if its target is missing
                storeFiles(effectiveOptions).stream()
                        .filter(path -> Files.notExists(path, LinkOption.NOFOLLOW_LINKS))
                        .forEach(newFiles::add);

                testKeyStores = CertificateTestHelpers.createKeyAndTrustStores(effectiveOptions);
                created = true;
            } finally {
                if (!created) {
                    delete(newFiles);
                }
            }
        }
    }

    /**
     * Deletes any files that were created, if called with the context that created them.
     *
     * @param context extension context
     */
    @Override
    public void afterAll(@NonNull ExtensionContext context) {
        if (context != owningContext) {
            LOG.trace("[{}] This context did not create the key stores so not removing them",
                    testClassNameOrNull(context));
            return;
        }

        var keyStorePath = testKeyStores.keyStorePath();
        var trustStorePath = testKeyStores.trustStorePath();
        owningContext = null;
        testKeyStores = null;

        if (nonNull(keyStorePath) && nonNull(trustStorePath)) {
            delete(List.of(keyStorePath, trustStorePath));
        }
    }

    private static List<Path> storeFiles(CertOptions options) {
        var certDir = options.certDir();
        if (isNull(certDir)) {
            return List.of();
        }
        return List.of(
                certDir.resolve(options.keyStoreFileName()),
                certDir.resolve(options.trustStoreFileName()));
    }

    private void delete(List<Path> files) {
        files.forEach(TestKeyStoresExtension::deleteIfExists);

        if (nonNull(tempDirectory)) {
            deleteRecursively(tempDirectory);
            tempDirectory = null;
        }
    }

    private static void deleteRecursively(Path directory) {
        try (var paths = Files.walk(directory)) {
            paths.sorted(reverseOrder()).forEach(TestKeyStoresExtension::deleteIfExists);
        } catch (IOException | UncheckedIOException e) {
            LOG.warn("Unable to delete directory: {}", directory, e);
        }
    }

    // Failures are only logged, so that they don't stop other deletions or hide an earlier error
    private static void deleteIfExists(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            LOG.warn("Unable to delete: {}", path, e);
        }
    }

    /**
     * Builder for {@link TestKeyStoresExtension}.
     */
    public static class Builder {

        @Nullable
        private Boolean onFileSystem;

        private CertOptions options = CertOptions.defaultOptions();

        private Builder() {
        }

        /**
         * Keep the stores in memory. This is the default, unless the options have a {@code certDir}.
         *
         * @return this builder
         */
        public Builder inMemory() {
            onFileSystem = false;
            return this;
        }

        /**
         * Write the stores to disk, in a temporary directory unless the options have a {@code certDir}.
         *
         * @return this builder
         */
        public Builder onFileSystem() {
            onFileSystem = true;
            return this;
        }

        /**
         * Use the given options to create the certificates and stores.
         *
         * @param options the options
         * @return this builder
         * @throws IllegalArgumentException if options is null
         */
        public Builder withOptions(CertOptions options) {
            checkArgumentNotNull(options, "options must not be null");
            this.options = options;
            return this;
        }

        /**
         * Build a new extension.
         *
         * @return a new extension
         * @throws IllegalStateException if {@code inMemory} was requested, but the options have a {@code certDir}
         */
        public TestKeyStoresExtension build() {
            var hasCertDir = nonNull(options.certDir());
            checkState(!(Boolean.FALSE.equals(onFileSystem) && hasCertDir),
                    "inMemory cannot be used with options that have a certDir");

            var useFileSystem = nonNull(onFileSystem) ? onFileSystem.booleanValue() : hasCertDir;
            return new TestKeyStoresExtension(useFileSystem, options);
        }
    }
}
