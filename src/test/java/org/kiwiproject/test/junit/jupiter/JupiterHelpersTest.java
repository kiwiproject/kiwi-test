package org.kiwiproject.test.junit.jupiter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtensionContext;

import java.util.Optional;

@DisplayName("JupiterHelpers")
class JupiterHelpersTest {

    @Test
    void shouldReturnTestClassName() {
        var context = mock(ExtensionContext.class);
        when(context.getTestClass()).thenReturn(Optional.of(JupiterHelpersTest.class));

        assertThat(JupiterHelpers.testClassNameOrNull(context)).isEqualTo(JupiterHelpersTest.class.getName());
    }

    @Test
    void shouldReturnNull_WhenThereIsNoTestClass() {
        var context = mock(ExtensionContext.class);
        when(context.getTestClass()).thenReturn(Optional.empty());

        assertThat(JupiterHelpers.testClassNameOrNull(context)).isNull();
    }
}
