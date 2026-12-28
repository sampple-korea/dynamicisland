package dev.android.dynamicisland.island.source;

import static org.junit.Assert.assertNull;

import java.io.IOException;
import java.io.InputStream;
import org.junit.Test;

public class DexScanTest {
    @Test public void onlyMethodsTakingAStringCount() throws IOException {
        DexScan dex;
        try (InputStream in = getClass().getResourceAsStream("/dex-scan-sample.dex")) { dex = new DexScan(in.readAllBytes()); }
        assertNull("start() refers to it but takes nothing", dex.loadingString("sample/reply"));
        assertNull(dex.loadingString("sample/missing"));
    }
}
