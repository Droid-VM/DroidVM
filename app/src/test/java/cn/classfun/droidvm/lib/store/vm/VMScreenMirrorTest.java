package cn.classfun.droidvm.lib.store.vm;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import cn.classfun.droidvm.lib.store.base.DataItem;

/**
 * A local and a network output on one screen, stored as {@code exporter} + {@code mirror}. The
 * daemon reads the same two keys (command_common.h Screen::mirror/network), so what is pinned here
 * is the storage contract, not just the getters.
 */
public class VMScreenMirrorTest {
    private static VMScreenConfig screen(String id) {
        return VMScreenConfig.of(DataItem.newObject(), id);
    }

    @Test
    public void nativeWithVncMirrorKeepsNativeAsExporter() {
        var s = screen(VMScreenConfig.ID_GPU0);
        s.setOutputs(DisplayExporter.NATIVE, DisplayExporter.VNC,
            DisplayTransportCap.CPU, DisplayTransportCap.GPU);
        assertEquals(DisplayExporter.NATIVE, s.getExporter());
        assertEquals(DisplayExporter.VNC, s.getMirror());
        assertEquals(DisplayExporter.NATIVE, s.getLocalOutput());
        assertEquals(DisplayExporter.VNC, s.getNetworkOutput());
        // Each edge keeps its own ceiling, under its own key.
        assertEquals(DisplayTransportCap.CPU, s.getTransportCap());
        assertEquals(DisplayTransportCap.CPU, s.getEdgeTransportCap(DisplayExporter.NATIVE));
        assertEquals(DisplayTransportCap.GPU, s.getEdgeTransportCap(DisplayExporter.VNC));
        assertEquals("gpu", s.item.optString("mirror_transport_cap", ""));
    }

    @Test
    public void networkOnlyIsTheExporter() {
        var s = screen(VMScreenConfig.ID_GPU0);
        s.setOutputs(DisplayExporter.NONE, DisplayExporter.WEBRTC, null, DisplayTransportCap.CPU);
        assertEquals(DisplayExporter.WEBRTC, s.getExporter());
        assertEquals(DisplayExporter.NONE, s.getMirror());
        assertEquals(DisplayExporter.NONE, s.getLocalOutput());
        assertEquals(DisplayExporter.WEBRTC, s.getNetworkOutput());
        assertEquals(DisplayTransportCap.CPU, s.getTransportCap());
    }

    @Test
    public void simplefbAndKmsDoNotMirror() {
        var fb = screen(VMScreenConfig.ID_SIMPLEFB);
        fb.setOutputs(DisplayExporter.NATIVE, DisplayExporter.VNC, null, null);
        assertEquals(DisplayExporter.NATIVE, fb.getExporter());
        assertEquals(DisplayExporter.NONE, fb.getNetworkOutput());
        var kms = screen(VMScreenConfig.ID_GPU0);
        kms.setOutputs(DisplayExporter.KMS, DisplayExporter.VNC, null, null);
        assertEquals(DisplayExporter.KMS, kms.getLocalOutput());
        assertEquals(DisplayExporter.NONE, kms.getNetworkOutput());
    }

    @Test
    public void storedMirrorBesideANetworkExporterIsIgnored() {
        var s = screen(VMScreenConfig.ID_GPU0);
        s.item.set("exporter", "vnc");
        s.item.set("mirror", "webrtc");
        assertEquals(DisplayExporter.VNC, s.getNetworkOutput());
        assertEquals(DisplayExporter.NONE, s.getMirror());
    }

    @Test
    public void droppingTheLocalOutputMovesTheNetworkCeiling() {
        var s = screen(VMScreenConfig.ID_GPU0);
        s.setOutputs(DisplayExporter.NATIVE, DisplayExporter.VNC,
            DisplayTransportCap.GPU, DisplayTransportCap.CPU);
        s.setOutputs(DisplayExporter.NONE, DisplayExporter.VNC,
            null, s.getEdgeTransportCap(DisplayExporter.VNC));
        assertEquals(DisplayExporter.VNC, s.getExporter());
        assertEquals(DisplayTransportCap.CPU, s.getTransportCap());
    }
}
