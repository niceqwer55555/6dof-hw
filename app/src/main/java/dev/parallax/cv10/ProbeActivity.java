package dev.parallax.cv10;

import android.Manifest;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.ViewGroup.LayoutParams;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.freedesktop.monado.openxr_runtime.ParallaxHeadProbe;
import org.freedesktop.monado.openxr_runtime.ParallaxHandCapture;
import org.freedesktop.monado.openxr_runtime.ParallaxVisualProbe;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

public final class ProbeActivity extends Activity {
    private static final int CAMERA_REQUEST = 1;
    private static final String USB_PERMISSION = "dev.parallax.cv10.USB_PERMISSION";
    private enum Mode { VIDEO, OEM, VISUAL, HANDS }

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private UsbManager usb;
    private Button sample;
    private Button head;
    private Button visual;
    private Button replayVisual;
    private Button openXr;
    private Button handCapture;
    private CheckBox recordReplay;
    private TextView status;
    private TextView openXrHands;
    private Mode mode;

    private final BroadcastReceiver permissionResult = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!USB_PERMISSION.equals(intent.getAction())) {
                return;
            }
            UsbDevice device = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
            if (device != null && isLocator(device) && usb.hasPermission(device)) {
                capture(device);
            } else {
                showResult("没有获得定位器的 USB 访问权限。");
            }
        }
    };

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        usb = getSystemService(UsbManager.class);
        var filter = new IntentFilter(USB_PERMISSION);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(permissionResult, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(permissionResult, filter);
        }

        var scroll = new ScrollView(this);
        var content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(20 * getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding, padding, padding);
        sample = new Button(this);
        sample.setText("采样定位器 USB 视频");
        sample.setOnClickListener(view -> {
            mode = Mode.VIDEO;
            requestCapture();
        });
        content.addView(sample, LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        if (ParallaxHeadProbe.available(this)) {
            head = new Button(this);
            head.setText("测试实时头显 SLAM");
            head.setOnClickListener(view -> {
                mode = Mode.OEM;
                requestCapture();
            });
            content.addView(head, LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            recordReplay = new CheckBox(this);
            recordReplay.setText("保存本次双目画面和 IMU，供离线回放");
            content.addView(recordReplay, LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        }
        visual = new Button(this);
        visual.setText("测试实时双目定位");
        visual.setOnClickListener(view -> {
            mode = Mode.VISUAL;
            requestCapture();
        });
        content.addView(visual, LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        replayVisual = new Button(this);
        replayVisual.setText("回放上次录像（双目定位）");
        replayVisual.setOnClickListener(view -> captureVisual(null));
        content.addView(replayVisual, LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        if (OpenXrCheck.available()) {
            openXr = new Button(this);
            openXr.setText("检查 OpenXR 头显与手柄 · 点按 Touch / 长按 Generic");
            openXr.setOnClickListener(view -> checkOpenXr(false));
            openXr.setOnLongClickListener(view -> { checkOpenXr(true); return true; });
            content.addView(openXr, LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            openXrHands = new TextView(this);
            openXrHands.setTextSize(18);
            openXrHands.setText("左手柄 · 待检查\n右手柄 · 待检查");
            content.addView(openXrHands, LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        }
        handCapture = new Button(this);
        handCapture.setText("采样原厂双手柄");
        handCapture.setOnClickListener(view -> {
            mode = Mode.HANDS;
            requestCapture();
        });
        content.addView(handCapture, LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        status = new TextView(this);
        status.setText("连接原厂 6DoF 定位模组后开始采样。");
        status.setTextSize(16);
        status.setTextIsSelectable(true);
        content.addView(status, LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        scroll.addView(content);
        setContentView(scroll);
        setButtonsEnabled(true);
    }

    private static boolean isLocator(UsbDevice device) {
        return device.getVendorId() == 0x12d1 && device.getProductId() == 0x3a09;
    }

    private void requestCapture() {
        var locators = usb.getDeviceList().values().stream()
                .filter(ProbeActivity::isLocator).collect(Collectors.toList());
        if (locators.size() != 1) {
            showResult("接入一个 12d1:3a09 定位模组后再试。");
            return;
        }
        UsbDevice device = locators.get(0);
        setButtonsEnabled(false);
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.CAMERA}, CAMERA_REQUEST);
        } else if (usb.hasPermission(device)) {
            capture(device);
        } else {
            var result = new Intent(USB_PERMISSION).setPackage(getPackageName());
            var pending = PendingIntent.getBroadcast(this, 0, result,
                    PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_MUTABLE);
            usb.requestPermission(device, pending);
        }
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == CAMERA_REQUEST) {
            if (grants.length == 1 && grants[0] == PackageManager.PERMISSION_GRANTED) {
                requestCapture();
            } else {
                showResult("Android 需要相机权限才能访问 USB 视频接口。");
            }
        }
    }

    private void capture(UsbDevice device) {
        if (mode == Mode.OEM) {
            captureHead(device);
            return;
        }
        if (mode == Mode.VISUAL) {
            captureVisual(device);
            return;
        }
        if (mode == Mode.HANDS) {
            captureHands(device);
            return;
        }
        status.setText("正在与定位模组协商视频并采样，约需几秒。");
        Path file = getFilesDir().toPath().resolve("sample-frame.bin");
        Path trace = getFilesDir().toPath().resolve("frame-trace.csv");
        worker.execute(() -> {
            String message;
            try {
                Files.deleteIfExists(file);
                Files.deleteIfExists(trace);
                var capture = LocatorVideo.capture(usb, device);
                var frames = capture.frames();
                Files.write(trace, frames.trace().getBytes(StandardCharsets.UTF_8));
                message = "可用帧：" + frames.frames() + "\n不完整帧：" + frames.discarded()
                        + "\n元数据或时间戳无效：" + frames.timestampRejected()
                        + "\n无效 UVC 头：" + frames.badHeaders()
                        + "\n协商负载：" + capture.payloadBytes() + " 字节"
                        + "\n短传输：" + capture.shortReads() + "，读取失败：" + capture.failedReads();
                if (frames.sampleFrame() != null) {
                    Files.write(file, frames.sampleFrame());
                    message += "\n曝光范围（微秒）：" + frames.minExposureUs() + "–"
                            + frames.maxExposureUs() + "\nA/B 字段为 0 的帧："
                            + frames.phaseZeroFrames()
                            + "\n最长曝光的完整帧已保存在应用私有目录：sample-frame.bin";
                }
            } catch (IOException | RuntimeException error) {
                message = "采样失败：" + error.getMessage();
            }
            String result = message;
            runOnUiThread(() -> {
                if (!isDestroyed()) {
                    showResult(result);
                }
            });
        });
    }

    private Path savedRecording() {
        return getFilesDir().toPath().resolve("head-replay.pxl");
    }

    private void captureHands(UsbDevice device) {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        status.setText("正在读取定位器和双手柄标定。");
        Path data = getFilesDir().toPath();
        worker.execute(() -> {
            String message;
            try {
                var result = ParallaxHandCapture.capture(usb, device,
                        (seconds, frames, validClock) -> LocatorVideo.capture(usb, device, seconds, frames, validClock),
                        data.resolve("kit-hands.csv"), data.resolve("kit-hands-optical.pxc.z"),
                        () -> runOnUiThread(() -> {
                            if (!isDestroyed()) status.setText("正在采样 20 秒。先移动左手柄并按键，再换右手柄。");
                        }));
                message = String.format(Locale.ROOT,
                        "左手：%d 条，按键掩码 0x%02X，标定 %d 字节\n"
                                + "右手：%d 条，按键掩码 0x%02X，标定 %d 字节\n短曝光双目帧：%d",
                        result.left(), result.leftButtons(), result.leftCalibrationBytes(),
                        result.right(), result.rightButtons(), result.rightCalibrationBytes(), result.optical());
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                message = "双手柄采样已停止。";
            } catch (IOException | RuntimeException error) {
                message = "双手柄采样失败：" + error.getMessage();
            }
            String result = message;
            runOnUiThread(() -> {
                if (!isDestroyed()) {
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    showResult(result);
                }
            });
        });
    }

    private void checkOpenXr(boolean generic) {
        setButtonsEnabled(false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        openXrHands.setText("左手柄 · 等待 OpenXR 输入\n右手柄 · 等待 OpenXR 输入");
        status.setText((generic ? "Generic" : "Touch")+" 正在检查，约 15 秒。扣扳机、按握把或拨摇杆，观察左右手柄的数值。");
        Path output = getFilesDir().toPath().resolve(generic ? "openxr-generic.csv" : "openxr-pose.csv");
        worker.execute(() -> {
            String message;
            try {
                Files.deleteIfExists(output);
                String[] result = OpenXrCheck.collect(this, 15, generic, (la, lt, lg, lx, ly, ra, rt, rg, rx, ry) -> {
                    String left = handReadings("左手柄", la, lt, lg, lx, ly);
                    String right = handReadings("右手柄", ra, rt, rg, rx, ry);
                    runOnUiThread(() -> {
                        if (!isDestroyed()) openXrHands.setText(left + "\n" + right);
                    });
                });
                message = result[0];
                if (!result[1].isEmpty()) Files.write(output, result[1].getBytes(StandardCharsets.UTF_8));
            } catch (IOException | RuntimeException | LinkageError error) {
                message = "OpenXR 检查失败：" + error.getMessage();
            }
            String finalMessage = message;
            runOnUiThread(() -> {
                if (!isDestroyed()) {
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    openXrHands.append("\n检测结束，以上是最后一帧输入。");
                    showResult(finalMessage);
                }
            });
        });
    }

    private static String handReadings(String hand, int active, float trigger, float grip, float x, float y) {
        if (active == 0) return hand + " · 未收到 OpenXR 输入";
        String pull = (active & 1) != 0 ? String.format(Locale.ROOT, "%.0f%%", 100 * trigger) : "—";
        String squeeze = (active & 2) != 0 ? String.format(Locale.ROOT, "%.0f%%", 100 * grip) : "—";
        String stick = (active & 4) != 0 ? String.format(Locale.ROOT, "(%.2f, %.2f)", x, y) : "—";
        String pose = (active & 24) != 24 ? "等待握持与瞄准姿态"
                : (active & 32) == 0 ? "指向可用 · 无房间定位" : "指向可用 · 空间跟踪";
        return hand + " · " + pose + "\n扳机 " + pull + "　握把 " + squeeze + "　摇杆 " + stick;
    }

    private void captureVisual(UsbDevice device) {
        boolean live = device != null;
        setButtonsEnabled(false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        status.setText(live ? "正在读取标定。请将眼镜朝向明亮、纹理清晰的物体并保持静止。"
                : "正在 Y700 本机处理保存的录像。");
        Path output = getFilesDir().toPath().resolve(live ? "live-stereo-pose.csv" : "replay-stereo-pose.csv");
        String gyroPrefix = live ? "live" : "replay";
        Path gyroOutput = getFilesDir().toPath().resolve(gyroPrefix + "-gyro-pose.csv");
        Path gyroCheck = getFilesDir().toPath().resolve(gyroPrefix + "-gyro-check.csv");
        worker.execute(() -> {
            String message;
            try {
                Files.deleteIfExists(output);
                Files.deleteIfExists(gyroOutput);
                Files.deleteIfExists(gyroCheck);
                var result = live
                        ? ParallaxVisualProbe.live(usb, device,
                                (seconds, frames, validClock) -> {
                                    var captured = LocatorVideo.capture(usb, device, seconds, frames, validClock);
                                    Files.write(getFilesDir().toPath().resolve("live-uvc-trace.csv"),
                                            captured.frames().trace().getBytes(StandardCharsets.UTF_8));
                                    Log.i("Parallax", "UVC frames=" + captured.frames().frames()
                                            + ", incomplete=" + captured.frames().discarded()
                                            + ", rejected time=" + captured.frames().timestampRejected()
                                            + ", read failures=" + captured.failedReads());
                                },
                                () -> runOnUiThread(() -> {
                                    if (!isDestroyed()) status.setText("双目参考已建立，可以缓慢平移。");
                                }))
                        : ParallaxVisualProbe.replay(savedRecording());
                Files.write(output, result.csv().getBytes(StandardCharsets.UTF_8));
                Files.write(gyroOutput, result.gyroCsv().getBytes(StandardCharsets.UTF_8));
                Files.write(gyroCheck, result.comparisonCsv().getBytes(StandardCharsets.UTF_8));
                message = String.format(Locale.ROOT,
                        "相机位姿：%d / %d 帧\n长曝光帧：%d，处理队列丢帧：%d\n"
                                + "关键帧：%d，地图点：%d\n单帧计算：中位 %.1f ms，P95 %.1f ms",
                        result.solved(), result.processed(), result.received(), result.dropped(),
                        result.keyframe(), result.landmarks(), result.medianMs(), result.p95Ms());
                message += "\nIMU：" + result.imuSamples() + " 条，90 Hz 姿态输出：" + result.gyroSamples() + " 条";
                if (result.compared() > 0) {
                    message += String.format(Locale.ROOT, "\n相对下一帧的角差 P95：陀螺预测 %.2f°，保持上一帧 %.2f°",
                            result.gyroErrorP95(), result.holdErrorP95());
                }
                if (live) {
                    if (result.processed() == 0) message += "\n双目匹配点不足。请对准明亮、有纹理的场景。";
                }
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                message = "双目定位已停止。";
            } catch (IOException | RuntimeException | LinkageError error) {
                message = "双目定位失败：" + error.getMessage();
            }
            String result = message;
            runOnUiThread(() -> {
                if (!isDestroyed()) {
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    showResult(result);
                }
            });
        });
    }

    private void captureHead(UsbDevice device) {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        status.setText("正在读取标定并运行头显 SLAM，采样约 15 秒。");
        Path trace = getFilesDir().toPath().resolve("head-pose-trace.csv");
        Path frameTrace = getFilesDir().toPath().resolve("head-slam-trace.csv");
        Path replay = recordReplay.isChecked() ? savedRecording() : null;
        worker.execute(() -> {
            String message;
            Path staging = null;
            try {
                Files.deleteIfExists(trace);
                Files.deleteIfExists(frameTrace);
                if (replay != null) staging = Files.createTempFile(replay.getParent(), "head-replay", ".tmp");
                var result = ParallaxHeadProbe.run(this, usb, device,
                        (seconds, frames) -> LocatorVideo.capture(usb, device, seconds, frames), staging);
                Files.write(trace, result.poseTrace().getBytes(StandardCharsets.UTF_8));
                Files.write(frameTrace, result.frameTrace().getBytes(StandardCharsets.UTF_8));
                if (staging != null) Files.move(staging, replay, StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
                message = "送入 SLAM 的 IMU 记录：" + result.imuSamples()
                        + "\n送入 SLAM 的长曝光双目帧：" + result.stereoPairs()
                        + "\n有效且时间戳不同的位姿：" + result.poses();
                if (replay != null) message += "\n回放文件已保存到应用私有目录。";
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                message = "头显 SLAM 试验已停止。";
            } catch (IOException | RuntimeException error) {
                message = "头显 SLAM 试验失败：" + error.getMessage();
            } finally {
                if (staging != null) staging.toFile().delete();
            }
            String result = message;
            runOnUiThread(() -> {
                if (!isDestroyed()) {
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    showResult(result);
                }
            });
        });
    }

    private void showResult(String result) {
        status.setText(result);
        setButtonsEnabled(true);
    }

    private void setButtonsEnabled(boolean enabled) {
        sample.setEnabled(enabled);
        if (head != null) head.setEnabled(enabled);
        if (recordReplay != null) recordReplay.setEnabled(enabled);
        visual.setEnabled(enabled);
        replayVisual.setEnabled(enabled && Files.isRegularFile(savedRecording()));
        if (openXr != null) openXr.setEnabled(enabled);
        handCapture.setEnabled(enabled);
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(permissionResult);
        worker.shutdownNow();
        super.onDestroy();
    }
}
