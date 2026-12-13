package org.freedesktop.monado.openxr_runtime;

import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;

import java.io.BufferedOutputStream;
import java.io.BufferedWriter;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/** Records synchronized controller input and short-exposure optical samples for the CV10 kit. */
public final class ParallaxHandCapture {
    private static final int SECONDS = 20;

    public record Report(int left, int right, int leftButtons, int rightButtons, int optical,
                         int leftCalibrationBytes, int rightCalibrationBytes) {}

    private ParallaxHandCapture() {}

    public static Report capture(UsbManager usb, UsbDevice device, ParallaxVisualProbe.VideoInput camera,
                                 Path inputs, Path optics, Runnable ready) throws IOException, InterruptedException {
        try (var hid = Cv10KitHid.open(usb, device)) {
            byte[] locator = calibration(hid, Cv10KitCalibration.Component.LOCATOR);
            byte[] leftCal = calibration(hid, Cv10KitCalibration.Component.LEFT);
            byte[] rightCal = calibration(hid, Cv10KitCalibration.Component.RIGHT);
            var headClock = new AtomicLong();
            var start = new AtomicLong();
            var worker = Executors.newSingleThreadExecutor();
            var frames = worker.submit(() -> recordImages(camera, optics, locator, leftCal, rightCal, headClock, start, ready));
            try (var csv = Files.newBufferedWriter(inputs)) {
                csv.write("host_ns,locator_ns,side,controller_ns,clock_ticks,clock_multiplier,buttons,touches,"
                        + "grip_touch,battery,stick_x,stick_y,trigger,grip,ax,ay,az,gx,gy,gz\n");
                var left = new InputCounter();
                var right = new InputCounter();
                long waitUntil = System.nanoTime() + TimeUnit.SECONDS.toNanos(6);
                while (!frames.isDone()) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                    if (start.get() == 0 && System.nanoTime() > waitUntil) {
                        throw new IOException("没有收到用于手柄定位的短曝光画面。");
                    }
                    byte[] bytes = hid.read(40);
                    if (bytes == null) continue;
                    long arrival = System.nanoTime();
                    var head = Cv10KitReport.head(bytes);
                    if (head != null) headClock.set(head.deviceNs);
                    left.add(csv, 'L', arrival, headClock.get(), Cv10KitReport.hand(bytes, false));
                    right.add(csv, 'R', arrival, headClock.get(), Cv10KitReport.hand(bytes, true));
                }
                int count;
                try {
                    count = frames.get();
                } catch (ExecutionException error) {
                    Throwable cause = error.getCause();
                    throw new IOException("手柄光学采集失败：" + cause.getMessage(), cause);
                }
                return new Report(left.count, right.count, left.buttons, right.buttons, count,
                        leftCal.length, rightCal.length);
            } finally {
                frames.cancel(true);
                worker.shutdownNow();
                worker.awaitTermination(1, TimeUnit.SECONDS);
            }
        }
    }

    private static byte[] calibration(Cv10KitHid hid, Cv10KitCalibration.Component item) throws InterruptedException {
        try {
            var record = Cv10KitCalibration.read(hid, item);
            return record == null ? new byte[0] : record.data;
        } catch (IOException unavailable) {
            return new byte[0];
        }
    }

    private static int recordImages(ParallaxVisualProbe.VideoInput camera, Path optics, byte[] locator, byte[] left,
                                    byte[] right, AtomicLong headClock, AtomicLong start, Runnable ready)
            throws IOException {
        var compressor = new Deflater(Deflater.BEST_SPEED);
        try (var output = new DataOutputStream(new DeflaterOutputStream(
                new BufferedOutputStream(Files.newOutputStream(optics)), compressor, 65536))) {
            output.writeInt(0x50584331); // PXC1
            for (byte[] block : new byte[][] {locator, left, right}) {
                output.writeInt(block.length);
                output.write(block);
            }
            int[] count = {0}, shortFrames = {0};
            camera.capture(SECONDS, bytes -> {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                var metadata = Cv10KitReport.frame(buffer, Cv10KitReport.FRAME_WIDTH, 1);
                if (metadata == null || metadata.frameMarker == 0 || shortFrames[0]++ % 3 != 0) return;
                var stereo = Cv10KitReport.stereo(buffer, Cv10KitReport.FRAME_WIDTH, 1);
                if (stereo == null) return;
                long host = System.nanoTime();
                if (start.compareAndSet(0, host)) ready.run();
                try {
                    output.writeLong(host);
                    output.writeLong(metadata.deviceNs);
                    output.writeInt((int) metadata.frameNumber);
                    output.writeShort(metadata.exposureUs);
                    output.write(stereo.camera0);
                    output.write(stereo.camera1);
                    count[0]++;
                } catch (IOException error) {
                    throw new UncheckedIOException(error);
                }
            }, clock -> clock > 0 && Math.abs(headClock.get() - clock) < 250_000_000L);
            return count[0];
        } finally {
            compressor.end();
        }
    }

    private static final class InputCounter {
        int count;
        int buttons;
        long lastTime;

        void add(BufferedWriter csv, char side, long host, long locator, Cv10KitReport.Hand hand) throws IOException {
            if (hand == null || hand.deviceNs == lastTime) return;
            lastTime = hand.deviceNs;
            count++;
            buttons |= hand.buttons;
            csv.write(host + "," + locator + "," + side + "," + hand.deviceNs + "," + hand.clockTicks + ","
                    + hand.clockMultiplier + "," + hand.buttons + "," + hand.touches + "," + hand.gripTouch + ","
                    + hand.batteryField + "," + hand.stickX + "," + hand.stickY + "," + hand.trigger + "," + hand.grip
                    + "," + hand.ax + "," + hand.ay + "," + hand.az + "," + hand.gx + "," + hand.gy + "," + hand.gz
                    + "\n");
        }
    }
}
