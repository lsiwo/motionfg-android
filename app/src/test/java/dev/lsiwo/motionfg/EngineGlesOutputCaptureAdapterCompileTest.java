package dev.lsiwo.motionfg;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;

import java.lang.reflect.Modifier;
import org.junit.Test;

/** Ensures the opt-in GLES capture adapter remains a compiled test-only type. */
public final class EngineGlesOutputCaptureAdapterCompileTest {
    @Test
    public void adapterIsPresentAndPackagePrivate() {
        Class<?> adapter = EngineGlesOutputCaptureAdapter.class;
        assertNotNull(adapter);
        assertFalse(Modifier.isPublic(adapter.getModifiers()));
    }
}
