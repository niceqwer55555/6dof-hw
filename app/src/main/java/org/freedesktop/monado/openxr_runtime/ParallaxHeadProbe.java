// SPDX-License-Identifier: GPL-3.0-or-later
package org.freedesktop.monado.openxr_runtime;

import android.content.Context;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/** Standalone live experiment with the CV10 head SLAM ABI. */
public final class ParallaxHeadProbe {
    private static final int SECONDS = 15;

    @FunctionalInterface
    public interface VideoInput {
        void capture(int seconds, Consumer<byte[]> frames) throws IOException;
    }

    public record Result(int imuSamples, int stereoPairs, int poses, String poseTrace, String frameTrace) {}

    private ParallaxHeadProbe() {}

    public static boolean available(Context context) {
        return Cv10KitSlam.available(context);
    }

    public static Result run(Context context, UsbManager usb, UsbDevice device, VideoInput video, Path recording)
            throws IOException, InterruptedException {
        AtomicReference<Cv10KitReport.StereoFrame> latest = new AtomicReference<>();
        var cameraWorker = Executors.newSingleThreadExecutor();
        try (Cv10KitHid hid = Cv10KitHid.open(usb, device)) {
            var calibration = Cv10KitCalibration.read(hid, Cv10KitCalibration.Component.LOCATOR);
            if (calibration == null) throw new IOException("读不到定位器标定。");
            byte[] parameters = Cv10KitSlamParameters.encode(Cv10KitCalibration.locatorCameras(calibration.data),
                    Cv10KitCalibration.locatorImu(calibration.data));
            try (var slam = new Cv10KitSlam(context, parameters);
                 var replay = recording == null ? null
                         : new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(recording)))) {
                if (replay != null) {
                    replay.writeInt(0x50584c31); // PXL1
                    replay.write(parameters);
                }
                var streaming = cameraWorker.submit(() -> {
                    // Copy both views before the USB buffer is reused.
                    video.capture(SECONDS + 2, packed -> {
                        var frame = Cv10KitReport.trackingFrame(ByteBuffer.wrap(packed));
                        if (frame != null) latest.set(frame);
                    });
                    return null;
                });
                try {
                    return track(hid, slam, latest, streaming, replay);
                } finally {
                    streaming.cancel(true);
                }
            }
        } finally {
            cameraWorker.shutdownNow();
        }
    }

    private static Result track(Cv10KitHid hid, Cv10KitSlam slam,
                                AtomicReference<Cv10KitReport.StereoFrame> latest,
                                java.util.concurrent.Future<?> streaming, DataOutputStream replay)
            throws IOException, InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(SECONDS);
        long lastImu = 0, lastStereo = 0;
        double lastPose = 0;
        int imuSamples = 0, stereoPairs = 0, poses = 0;
        byte[] buffer = new byte[Cv10KitReport.HeadPose.BYTES];
        var trace = new StringBuilder("device_seconds,x_m,y_m,z_m,qx,qy,qz,qw\n");
        var frames = new StringBuilder("frame,camera_ns,last_imu_ns,exposure_us,marker,left_mean,right_mean,"
                + "ax,ay,az,gx,gy,gz,pose_status,state0,state1,pose_seconds\n");
        Cv10KitReport.StereoFrame frame = null;
        Cv10KitReport.Head lastHead = null;
        while (!Thread.currentThread().isInterrupted() && System.nanoTime() < deadline) {
            if (streaming.isDone()) {
                try {
                    streaming.get();
                } catch (ExecutionException error) {
                    throw new IOException("视频取流中断：" + error.getCause().getMessage(), error.getCause());
                }
            }
            byte[] report = hid.read(40);
            Cv10KitReport.Head head = report == null ? null : Cv10KitReport.head(report);
            if (head != null && head.deviceNs > lastImu) {
                slam.push(head);
                if (replay != null) {
                    replay.writeByte(1);
                    replay.writeLong(head.deviceNs);
                    replay.writeFloat(head.ax);
                    replay.writeFloat(head.ay);
                    replay.writeFloat(head.az);
                    replay.writeFloat(head.gx);
                    replay.writeFloat(head.gy);
                    replay.writeFloat(head.gz);
                }
                lastImu = head.deviceNs;
                lastHead = head;
                imuSamples++;
            }
            if (frame == null) frame = latest.getAndSet(null);
            if (frame == null || frame.frame.deviceNs > lastImu) continue;
            if (frame.frame.deviceNs > lastStereo) {
                slam.push(frame);
                if (replay != null) {
                    replay.writeByte(2);
                    replay.writeLong(frame.frame.deviceNs);
                    replay.writeInt((int) frame.frame.frameNumber);
                    replay.writeShort(frame.frame.exposureUs);
                    replay.write(frame.camera0);
                    replay.write(frame.camera1);
                }
                lastStereo = frame.frame.deviceNs;
                stereoPairs++;
                int status = slam.queryPose(buffer);
                var pose = Cv10KitReport.headPose(buffer);
                frames.append(frame.frame.frameNumber).append(',').append(frame.frame.deviceNs)
                        .append(',').append(lastImu).append(',').append(frame.frame.exposureUs)
                        .append(',').append(frame.frame.frameMarker).append(',').append(meanLuma(frame.camera0))
                        .append(',').append(meanLuma(frame.camera1)).append(',').append(lastHead.ax)
                        .append(',').append(lastHead.ay).append(',').append(lastHead.az).append(',').append(lastHead.gx)
                        .append(',').append(lastHead.gy).append(',').append(lastHead.gz).append(',').append(status)
                        .append(',').append(pose.state0).append(',').append(pose.state1)
                        .append(',').append(pose.deviceSeconds).append('\n');
                if (status == 0 && pose.valid() && pose.deviceSeconds > lastPose) {
                    var hmd = pose.toHmd();
                    trace.append(pose.deviceSeconds).append(',').append(hmd.x).append(',')
                            .append(hmd.y).append(',').append(hmd.z).append(',').append(hmd.qx).append(',')
                            .append(hmd.qy).append(',').append(hmd.qz).append(',').append(hmd.qw).append('\n');
                    lastPose = pose.deviceSeconds;
                    poses++;
                }
            }
            frame = null;
        }
        return new Result(imuSamples, stereoPairs, poses, trace.toString(), frames.toString());
    }

    private static int meanLuma(byte[] image) {
        int total = 0;
        int count = 0;
        for (int row = 8; row < Cv10KitReport.CAMERA_HEIGHT; row += 16) {
            for (int col = 8; col < Cv10KitReport.CAMERA_WIDTH; col += 16) {
                total += Byte.toUnsignedInt(image[row * Cv10KitReport.CAMERA_WIDTH + col]);
                count++;
            }
        }
        return total / count;
    }
}
