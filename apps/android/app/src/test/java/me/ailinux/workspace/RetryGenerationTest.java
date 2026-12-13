package me.ailinux.workspace;

import org.junit.Test;
import static org.junit.Assert.*;

public class RetryGenerationTest {
    @Test public void replacedRetryCannotClearNewTimer() {
        RetryGeneration retry = new RetryGeneration();
        long first = retry.replace();
        retry.invalidate();
        long second = retry.replace();
        assertFalse(retry.isCurrent(first));
        assertTrue(retry.isCurrent(second));
    }
    @Test public void cancelledRetryCannotRunWithoutReplacement() {
        RetryGeneration retry = new RetryGeneration();
        long first = retry.replace();
        retry.invalidate();
        assertFalse(retry.isCurrent(first));
    }
}
