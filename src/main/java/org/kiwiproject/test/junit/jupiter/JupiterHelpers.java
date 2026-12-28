package org.kiwiproject.test.junit.jupiter;

import lombok.experimental.UtilityClass;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * Static utilities related to JUnit Jupiter.
 * <p>
 * Currently, this is only for internal usage only.
 */
@UtilityClass
class JupiterHelpers {

    /**
     * Returns the name of the class associated with the current test or container, or
     * null if one does not exist.
     *
     * @param context the extension context
     * @return the test class name
     */
    static String testClassNameOrNull(ExtensionContext context) {
        return context.getTestClass().map(Class::getName).orElse(null);
    }
}
