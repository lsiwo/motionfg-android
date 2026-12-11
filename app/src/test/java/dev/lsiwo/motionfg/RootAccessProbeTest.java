package dev.lsiwo.motionfg;

import org.junit.Test;
import static org.junit.Assert.*;

public final class RootAccessProbeTest {
    @Test public void acceptsOnlyCompatibleActiveModule() {
        RootAccessProbe.Result r = RootAccessProbe.parse("UID=0\nMAGISK=30000\nMODULE=ready\nGPU_HZ=525000000\n");
        assertEquals(RootAccessProbe.Status.READY, r.status);
        assertEquals(30000, r.magiskVersion);
        assertEquals("525000000", r.gpuClockHz);
    }
    @Test public void failsClosed() {
        assertEquals(RootAccessProbe.Status.NO_ROOT, RootAccessProbe.parse("UID=2000\nMAGISK=30000\nMODULE=ready").status);
        assertEquals(RootAccessProbe.Status.NO_MAGISK, RootAccessProbe.parse("UID=0\nMAGISK=\nMODULE=ready").status);
        assertEquals(RootAccessProbe.Status.MODULE_MISSING, RootAccessProbe.parse("UID=0\nMAGISK=30000\nMODULE=missing").status);
        assertEquals(RootAccessProbe.Status.MODULE_INACTIVE, RootAccessProbe.parse("UID=0\nMAGISK=30000\nMODULE=inactive").status);
        assertEquals(RootAccessProbe.Status.INCOMPATIBLE, RootAccessProbe.parse("UID=0\nMAGISK=30000\nMODULE=wrong").status);
        assertEquals(RootAccessProbe.Status.FAILED, RootAccessProbe.parse("UID=0\nMAGISK=30000\nMODULE=ready\nMODULE=missing").status);
        assertEquals("", RootAccessProbe.parse("UID=0\nMAGISK=30000\nMODULE=ready\nGPU_HZ=invalid").gpuClockHz);
    }
}
