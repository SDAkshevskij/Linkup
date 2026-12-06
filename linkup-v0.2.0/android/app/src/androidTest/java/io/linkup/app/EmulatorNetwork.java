package io.linkup.app;

import android.content.Context;
import android.net.ConnectivityManager;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Controls the test emulator's real network and restores its starting radio state. */
final class EmulatorNetwork implements AutoCloseable {
    private final ConnectivityManager network;
    private final boolean airplane;
    private final boolean wifi;

    private EmulatorNetwork(ConnectivityManager network,boolean airplane,boolean wifi) {
        this.network=network;
        this.airplane=airplane;
        this.wifi=wifi;
    }

    static EmulatorNetwork disconnect(Context context) throws IOException {
        boolean airplane="1".equals(shell("settings get global airplane_mode_on").trim());
        String wifi=shell("cmd wifi status");
        assertTrue("The emulator reports its Wi-Fi state",wifi.startsWith("Wifi is enabled")||wifi.startsWith("Wifi is disabled"));
        var fixture=new EmulatorNetwork(context.getSystemService(ConnectivityManager.class),airplane,wifi.startsWith("Wifi is enabled"));
        try {
            shell("cmd connectivity airplane-mode enable");
            shell("svc wifi disable");
            long deadline=SystemClock.elapsedRealtime()+15_000;
            while (fixture.network.getActiveNetwork()!=null && SystemClock.elapsedRealtime()<deadline) SystemClock.sleep(150);
            fixture.assertDisconnected();
            return fixture;
        } catch (IOException | RuntimeException | AssertionError failure) {
            try { fixture.close(); }
            catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    void assertDisconnected() { assertNull("The instrumentation test has no active network",network.getActiveNetwork()); }

    @Override public void close() throws IOException {
        if (!airplane) shell("cmd connectivity airplane-mode disable");
        shell(wifi?"svc wifi enable":"svc wifi disable");
        String expected=wifi?"Wifi is enabled":"Wifi is disabled";
        long deadline=SystemClock.elapsedRealtime()+10_000;
        do {
            if (shell("cmd wifi status").startsWith(expected)) return;
            SystemClock.sleep(150);
        } while (SystemClock.elapsedRealtime()<deadline);
        throw new IOException("Android did not restore the emulator's initial Wi-Fi state");
    }

    private static String shell(String command) throws IOException {
        var automation=InstrumentationRegistry.getInstrumentation().getUiAutomation();
        try (var input=new ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))) {
            return new String(input.readAllBytes(),StandardCharsets.UTF_8);
        }
    }
}
