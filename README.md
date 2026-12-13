# Parallax（视差）

在 Lenovo Y700 四代上验证 HUAWEI VR Glass CV10 原厂定位模组的双目输入，最终将头显和原厂左右手柄的真实空间位姿接入现有 Monado OpenXR。

## 在 Y700 上用双手柄操作 Wolvic

1. 接好 CV10 和 Par-CG012，唤醒两只原厂手柄。确认 OpenXR Runtime Broker 选择 **Parallax XR**。更新运行时之前先退出 VR 应用，避免旧会话断开。
2. 进入 **Parallax XR → 设置 → 扩展功能 → Huawei 6DoF Kit**。坐着浏览或看电影时选择「观影模式」，需要探身或横移视点时选择「空间模式」。只需要手柄指向时可以选「启用 Parallax 头显定位 + 双手柄指向（3DoF 模拟位置）」。按提示允许相机和 USB 访问，确认两手均显示「收到数据」。
3. 打开 Wolvic。面向前方，两只手柄水平前指，分别垂直按下摇杆并保持约 1 秒再松开。转动手腕移动白色射线，指向目标后扣下并松开食指扳机。某一侧偏移时可以单独回正。
4. 只有一条射线时，先唤醒对应手柄并查看套件页。若启动 VR 客户端后才接上定位器，请退出并重新打开客户端。退出 VR 后可在同页点「停止 OpenXR 定位」释放定位器。

### 观影模式与空间模式

切换前先退出 VR 应用，在套件页点击「停止 OpenXR 定位」，待停止后选择模式，再打开应用。头显参考系在 OpenXR 设备创建时确定。

- **观影模式**使用眼镜自身的 3DoF 转动，视点固定在设定眼高。关闭颈部模拟位移和背景定位，转头仍能看向屏幕外。左右、前后移动身体不会改变视点。仍可能有方向漂移。
- **空间模式**使用房间背景跟踪头部转动和位移，支持地面校准和画面水平微调。
- 两种模式都用定位器相机跟踪手柄灯环。观影模式按相机曝光时的眼镜朝向和固定视点计算握点，身体平移时手柄可能相对画面移动。需要手柄与房间物体保持对齐时使用空间模式。

用检测工具记录 15 秒，期间转头并交替前伸两只手柄。运行 `python tools/check_cinema.py openxr-pose.csv` 检查观影模式的 LOCAL 和 STAGE 视点、转动和双手光学定位。头显应输出标志 7，手柄有有效光学观测时应输出 15。

[Y700 观影模式 V6 实测](app/build/monado-preview/y700-jitter-v6-cinema.csv) 共 14.99 秒、1,162 次查询。LOCAL 位置始终为 (0, 0, 0) m，STAGE 始终为 (0, 1.5, 0) m。头显相对首次采样的最大转角为 34.72°。左、右握点分别有 1,137 和 1,052 次查询返回标志 15。该记录包含转头和手柄移动，只验证固定视点与手柄定位可同时工作，不能据此判断静止抖动或佩戴时的水平感。

### 华为原厂 6DoF 校准（实验）

进入 **Parallax XR → 设置 → 扩展功能 → Huawei 6DoF Kit**，启用「空间模式」。手柄与地面可以分别校准、分别清除，先后顺序不限。「观影模式」也可以校准手柄。

#### 手柄校准 · 无需背景

1. 眼镜正常朝前。将眼镜和两只手柄放在同一水平硬面上。唤醒手柄，让灯环自然支撑手柄，按键斜朝上。从镜腿向镜头前方看，X/Y 在左，A/B 在右。面对镜头时左右相反。两只灯环分别在镜头中线两侧，间隔 15～25 厘米，离镜头 30～50 厘米。
2. 打开「手柄校准」，点「开始采样」，静置 5 秒。无需输入桌高。预览显示相对原始光学坐标的平放高度变化，实际佩戴时的变化随距离和姿态而变。预览或关闭不会自动保存。
3. 点「临时试用」后可关闭弹窗，戴上眼镜，在 Wolvic 中水平握持，前后移动双手，检查虚拟握把高度和射线。试用时保持定位服务运行。回到「手柄校准」可保存或结束试用。停止定位后未保存的试用自动失效。房间内走动仍需有效的头显背景定位。
4. 「保存手柄校准」将调平与握点补偿保存在当前 Android 设备，按定位器标定和灯环模板区分。更换手机或平板后可以重新校准，无需重测硬件尺寸。「清除手柄校准」保留手动微调和本次地面参考。

#### 地面校准 · 可选

1. 只需眼镜。把眼镜放在水平面上，镜头朝向有细节的静止背景，如门框和家具。打开「地面校准」，输入平面离地高度（0～250 厘米，地面填 0），静置采样 5 秒。
2. 定位稳定后，核对镜片中心高度并点「应用到本次定位」。仅记住输入的平面高度。空间参考在本次定位有效，停止服务或定位器时钟重置后失效。没有背景或采样失败时保留原设置。清除地面参考不修改手柄校准。

[平面校准计算](app/src/main/java/org/freedesktop/monado/openxr_runtime/PlaneCalibration.java) 使用开发样机实测的镜片中心 22 mm、握把中心 25 mm。两者相差 3 mm。程序用定位器测得的重力方向调平光学坐标，再将两只灯环的高度分别与 3 mm 比较。调平和高度补偿一起应用于光学握点。头显姿态同步换基，避免调平两次。手柄失去光学观测时的估算位置只保留手动微调。当前使用灯环原点近似握把，转腕时仍会有误差。

校准专用匹配允许平放角度，要求每只手柄至少五颗共视灯。允许两只灯环在相差不超过 100 ms 的画面里分别被识别，每次观测只能配对一次。至少 30 对有效数据且覆盖 3.5 秒以上，检查稳定性、左右次序和高度差后才允许预览。佩戴和正常应用继续使用原有朝向限制。

复核静置录像时，可在下方双手柄回放命令的 APK 参数之后追加 `--plane`，并将输入换成平放采样。标准错误输出会报告双手同时识别的帧数和相对原始位置的平放高度变化。录像缺少定位器加速度，回放不能导出完整的调平参数。

### 手动高度微调

进入 **Parallax XR → 设置 → 扩展功能 → Huawei 6DoF Kit → 手动高度微调**。先让两只手柄水平前指，观察虚拟握把和手掌的高度差。虚拟握把偏高时点「下调 1」，每次下移 1 厘米，偏低时点「上调 1」。另有 5 厘米步进，范围为上下各 20 厘米。「归零」恢复默认值 0。设置会自动保存，按摇杆回正不会清除高度校准。

此项修正同时作用于 Parallax 双手柄光学定位和 3DoF 模拟位置。它在光学与估算位置混合后沿跟踪空间的竖直轴移动两个握把和射线起点，保留原指向角度、头显高度和跟踪标志。它适合两手稳定偏高或偏低。若转腕时高度差明显改变，仍需检查灯环原点与实际握点的相对位置。原厂 SDK 模式不使用此项设置。

3DoF 模式的旋转来自 IMU。软件根据头显、左右手和指向估算握持位置。光学实验模式另见下文。长时间使用可能产生航向漂移。手柄模型和射线由应用绘制，当前已验证 Wolvic 1.11。hello_xr 使用方块表示手柄。

## 双手柄光学定位实验

进入 **Parallax XR → 设置 → 扩展功能 → Huawei 6DoF Kit**。如有定位服务正在运行，请先退出 VR 应用，点击「停止 OpenXR 定位」。佩戴眼镜，面向光照充足、有丰富细节的静态背景，先放低双手，点击「空间模式 · 头显与双手柄 6DoF」。待背景参考就绪后，把两只手柄水平放在眼前约 35 厘米处，灯环相距约 15 厘米。居中、避免互相遮挡。套件页分别显示两只手在两路相机中匹配的灯数，例如「右手 光学 3/8 灯」表示第一路匹配 3 颗，第二路匹配 8 颗。下方累计帧数按图像匹配统计。进入应用后按住摇杆约 1 秒回正，用扳机点击。

- 套件页的「光学」表示灯环相对摄像头的位置来自双目观测。「估算」表示缺少近期可靠观测。房间定位还需要头显的背景参考有效，丢失时可面向原方向尝试恢复。
- 检测工具中「空间跟踪」表示 OpenXR 同时给出有效位置和跟踪标志。「无房间定位」包括相机仍可见灯环但头显丢失位置的情况。OpenXR 输出文件中标志 15 表示位置与方向均在跟踪，7 表示只有方向在跟踪。
- 当前以灯环模型原点代表手柄，眼睛至相机中点的前向偏移暂取 55 mm。旋转沿用独立 IMU 指向。绝对位置、长时间漂移、交叉手、翻转握持及快速运动还需要验证。

[光学匹配](app/src/main/java/org/freedesktop/monado/openxr_runtime/StereoHands.java) 使用原厂安装包内的 LED 几何和定位器出厂相机标定，提取短曝光亮点、反投影、三角化，以刚性三角形拟合灯环。首次识别每只手柄时至少需要 5 颗两眼共有的灯，通过佩戴朝向和重投影误差筛选。两手不能共用亮点。严格匹配后用全部已确认的双目灯点做一次位姿优化，只接受误差降低且位移、角度受限的结果。继续搜索仍用原始三角形姿态，避免改变下一帧的匹配范围。若一侧灯环被遮挡，可用 220 ms 以内的上次匹配辅助搜索。连续匹配仍要求当前两路画面各有至少 2 个观测点，其中至少一路有 6 个，至少 1 颗灯由两路共同观测。按两路视线重新拟合灯环并检查误差、位移和旋转变化。只有一颗共视灯时，重投影均方根误差上限从 2.1 收紧至 1.75 等效像素。重复或倒序帧不更新位置。此次朝向限制针对正常佩戴，早期桌面摆位不适用。

[实时处理](app/src/main/java/org/freedesktop/monado/openxr_runtime/OpticalHands.java) 使用独立线程，保留最新待处理帧。首次定位时，至少 7 颗共视灯且均方根误差不超过 1.2 等效像素即可使用首帧。距上次发布不超过 220 ms、位置相差不足 4 cm 时，至少 5 颗共视灯且误差不超过 1.5 等效像素也能立即恢复。其余情况要求连续两次观测符合时间和位移限制。小幅移动按采样间隔平滑，方向连续的移动会加快跟随，单帧突变限制首次位移。驱动以相机曝光时刻的头显位姿转换到应用空间。超过 130 ms 未更新、空间模式的头显位置失跟或观影模式的眼镜方向失跟时清除手柄位置跟踪标志，从最后一次光学观测起，显示位置保留至 180 ms，再按平滑曲线过渡至估算位置，360 ms 时完成。已进入回退时，重获光学定位后用 180 ms 从上次显示位置过渡回来。额外 50 ms 只影响显示，跟踪标志仍在 130 ms 后撤销。空间模式构建头显参考时忽略距相机 65 cm 以内的特征，避免手柄成为环境参考。

### Y700 佩戴对照测试

在同一实验版上分别做了两次约 15 秒的 OpenXR 检查。按握持空间 flags 为 15 统计。每次查询会读取最近的定位结果，查询次数与独立相机帧数不同。

| 佩戴情况 | 查询次数 | 头显位置跟踪 | 左手柄位置跟踪 | 右手柄位置跟踪 | 双手同时跟踪 | 同时跟踪时左手柄在左侧 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 左手拿 A/B，右手拿 X/Y | 1180 | 1165 | 1042 | 943 | 852 | 0 |
| 左手拿 X/Y，右手拿 A/B | 1169 | 963 | 779 | 224 | 120 | 120 |

在未交叉、正面对准时，左右次序与实际握持方式一致，保留现有硬件映射。第二次的右手柄在前伸后持续丢失位置跟踪，仍可读取指向。两轮背景参考和持握姿势不同，无法据此判断正确握持降低了跟踪率。记录为 app/build/monado-preview/y700-optical-swapped.csv 和 y700-optical-correct.csv。

### 连续匹配版右手前伸实测

Y700 的 15 秒 OpenXR 记录见 [y700-optical-follow-reach.csv](app/build/monado-preview/y700-optical-follow-reach.csv)。头显和左手在 1,208 次查询中均有位置跟踪，右手和双手同时跟踪均为 1,099 次（91.0%）。同时跟踪时，在头显坐标系中左手始终位于右手左侧。右手前 1.30 秒只有方向跟踪，首次定位后 1,103 次查询中有 1,099 次保持位置跟踪（99.6%）。约第 7 秒有两次短暂中断，共 4 次查询。右扳机从 0 到 100% 再回到 0，未检查应用内点击。

以头显坐标系中握持点的前向深度为准，第 2～4 秒右手中位深度 43.0 cm，第 9～15 秒为 21.0 cm。记录覆盖伸出后停留和收回，缺少最初前伸轨迹。此次未重现上次前伸后长时间失跟的现象。测试动作、背景参考与旧版不同，无法单独量化算法带来的提升。

### 稳定性测试

[OpticalHandsTest](tools/OpticalHandsTest.java) 覆盖首帧发布、短时重获、过期、时间倒退、位置突跳和移动响应。在 30 Hz 的确定性模拟输入下，静止段横向抖动均方根从 0.727 mm 降到 0.519 mm，随后以 24 cm/s 匀速移动时，滤波输出相对当前输入最大滞后约 3.63 mm。这个测试仅评估滤波，不反映佩戴时的绝对误差和端到端延迟。

用 [inspect_openxr_hands.py](tools/inspect_openxr_hands.py) 分析实测 CSV。每秒的中位位置与标准差以头显坐标系为准，单位为毫米，包含真实动作。按扳机值大于零的连续区间统计按压事件。首次跟踪表示开始记录后的第一次有效查询，不能单独用来推算从手柄入镜到识别的时延。

```powershell
python tools/inspect_openxr_hands.py app/build/monado-preview/y700-optical-follow-reach.csv app/build/monado-preview/y700-optical-stability.csv
```

### Y700 稳定性实测与短时失跟过渡

[15 秒记录](app/build/monado-preview/y700-optical-stability.csv) 来自加入共视点优化和自适应平滑之后、调整失跟过渡之前的版本。头显和左手位置跟踪 1,208/1,208，右手及双手同时跟踪 1,205/1,208，双手同时跟踪时左右顺序全部正确。采样开始前已看见双手，无法测算冷启动时间。右扳机记录到两次完整按压，峰值均为 100%，按下期间分别有 75/75 和 69/69 次查询保持位置跟踪。未测应用内点击。

按头显坐标系的右手握持点前向深度统计，第 0～3 秒中位数为 30.9 cm，第 6～8 秒为 44.9 cm，第 10～13 秒为 26.3 cm。第 5.937～5.962 秒连续三次查询只有方向跟踪，5.974 秒恢复，恢复时右手相邻查询位置变化约 55 mm。另有双手同步变化，伴随头显位置波动，仍需排查。

随后修改原生驱动的失跟显示过渡。Y700 上单独运行驱动中的过渡计算，从 0 到 400 ms 以 0.1 ms 步长检查了 4,001 个时间点，验证跟踪时限、位置保持、平滑回退单调性及头显失跟时的标志。修正后的佩戴效果待验证。

### 头显和双手同步抖动排查

旧版佩戴记录中，双手在相邻有效查询中同时移动超过 25 mm、位移向量差小于 3 mm 的情况出现了 10 次。部分事件发生在头显位置突变后。背景点集中在同一平面时，视觉姿态估计容易把旋转误差混入平移。

- 在双手柄光学模式下，[StereoOdometry](app/src/main/java/org/freedesktop/monado/openxr_runtime/StereoOdometry.java) 传递通过 RANSAC 筛选的背景点及对应视线。[GyroPose](app/src/main/java/org/freedesktop/monado/openxr_runtime/GyroPose.java) 用曝光时刻的陀螺仪预测约束旋转，按视线残差重新估计相机中心。背景点不足、分布过于集中或校正过大时拒绝更新。原有图像过期时限不变。
- 桌面测试时曾看到左右手短暂互换，造成约 16 cm 跳动。新版在选出最佳匹配前就根据近期位置和对侧灯环位置筛选候选，拒绝的位置不会覆盖最近的有效观测。没有强制规定左右手在画面中的顺序。
- 旧版首次检测结束后，后台手柄线程在头显销毁期间访问其历史，导致定位服务崩溃。现在后台线程只保存灯环相对位置，在有效的姿态查询中按曝光时间转换到房间坐标。多次启动和退出 OpenXR 检测后未再观察到该崩溃。

[最终佩戴记录](app/build/monado-preview/y700-still-final.csv) 共 1,188 次查询。头显跟踪 1,187 次，双手同时跟踪 1,142 次（96.1%），同时跟踪时左右顺序全部正确。未出现上述同步跳动。连续有效查询中，头显位置步长 P95 为 1.24 mm，左右手相对头显的步长 P95 均为 2.05 mm。仍有短暂失跟，最长连续 5 次查询。测试中含自然手部移动。不同轮次的背景、动作和握持方式不同，不能直接比较跟踪率或推算绝对精度。

在同一段横移录像中，用 Python OpenCV 提取相同的背景内点，向 Java 算法提供同步 IMU 和视觉解算结果。共 222 帧配对成功。相邻相机中心位移 P95 从 17.95 mm 降至 4.45 mm，起止窗口中位位置之间的距离从 232.21 mm 变为 232.13 mm。上述数据包含真实移动，未测量显示延迟。回放器使用前 15 帧挑选关键帧，实时服务只在其中抽样，结果不能当作实机帧率或静止精度。

以下命令需要本地 PXL 录像、NumPy、OpenCV 和 JDK 17。中间文件按新文件创建，重复运行时使用新的输出文件名。

```powershell
$src = 'app/src/main/java/org/freedesktop/monado/openxr_runtime'
$out = 'app/build/monado-preview'
javac --release 17 -encoding UTF-8 -d "$out/head-tests" "$src/GyroPose.java" tools/HeadStabilityTest.java tools/HeadReplay.java
java -cp "$out/head-tests" org.freedesktop.monado.openxr_runtime.HeadStabilityTest
python tools/prepare_head_replay.py .toolchain/upstream/head-replay.pxl "$out/head-replay.bin"
java -cp "$out/head-tests" org.freedesktop.monado.openxr_runtime.HeadReplay "$out/head-replay.bin"
python tools/inspect_still.py "$out/y700-optical-stability.csv" "$out/y700-still-final.csv"
```

### 静止微抖与重新定位

头显与握点的短时失跟需要单独检查。此前只看连续跟踪的相邻查询会漏掉这些跳动。[inspect_still.py](tools/inspect_still.py) 现在分别报告连续跟踪、失跟和恢复时的位置步长。手柄位置以头显为参考。手柄相对头显突然跳动，可能是头显先切换方向、下一帧手柄才更新到同一坐标系。

光学模式用可靠背景帧的旋转误差估计陀螺仪的持续零偏。头显恢复时保留上次显示位置，限制未经第二张图像确认的突变，按时间放宽速度上限。原生驱动用眼镜 IMU 对齐失跟前后的方向。滤波历史不会延长追踪有效期。双手握点按位移和方向连续性调节平滑力度，手柄指向只对低速微动做额外平滑。快速转腕、摇杆回正和位置跟踪标志保留原逻辑。

在下方双手回放命令的 javac 参数中追加 `"$src/HandPointer.java" tools/StationaryPoseTest.java tools/HandPointerTest.java`，再运行以下检查。

```powershell
java -cp "$out/hand-tests" org.freedesktop.monado.openxr_runtime.StationaryPoseTest
java -cp "$out/hand-tests" org.freedesktop.monado.openxr_runtime.HandPointerTest
```

同一模拟输入下，新旧版本的头显静止横向均方根分别为 0.363 和 0.693 mm，手柄在 30 Hz 下为 0.288 和 0.519 mm。以 24 cm/s 横移时，头显相对当前相机输入的最大滞后从 16.34 降到 14.35 mm，手柄从 3.63 增加到 4.88 mm。这些数字只反映滤波器响应，未测量实际显示延迟。

[Y700 第一轮佩戴记录](app/build/monado-preview/y700-jitter-b.csv) 中，首次从备用方向切换到光学定位时方向跳变 11.15°。随后两次恢复又有 4.34° 和 3.13° 的变化。[加入角度补偿后的复测](app/build/monado-preview/y700-jitter-c.csv) 中，头显连续 1,209 次位置跟踪有效。最初 2 秒较静止的 162 次查询中，头显和左右握点的相邻位置步长 P95 分别为 0.12、0.38、0.54 mm。其余时段有明显转动，手柄在第 8 至 11 秒附近失跟，重获时左右手柄一步跳动 252 和 194 mm。

后续版本在握点从估算位置回到光学位置时增加 180 ms 平滑过渡。连续光学更新不重新启动过渡。Y700 独立运行驱动过渡代码，模拟失跟 2.8 秒后握点相差 252.12 mm，80 Hz 查询下最大单步为 26.18 mm。位置追踪标志仍遵循观测时效，过渡期间的显示位置会暂时偏离观测位置。

[最终版静止佩戴记录](app/build/monado-preview/y700-jitter-d.csv) 共 14.997 秒。头显位置跟踪 1,195/1,195，双手同时跟踪 1,186/1,195（99.2%）。连续跟踪的相邻查询中，头显位置变化 P95 为 0.15 mm，角度变化 P95 为 0.052°，左右握点相对头显的位置变化 P95 为 0.46 和 0.54 mm。两手各有 4 次短暂失跟，恢复时相邻查询最大步长分别为 0.94 和 0.83 mm。该轮未覆盖长时间遮挡，未测 Wolvic 内显示延迟。各轮姿势和背景不同，不能直接据此计算佩戴改善百分比。

### 画面水平和左右移动

开启空间模式时面向有细节的静止背景，自然坐正，保持片刻。建立定位后，程序用约 0.45 秒稳定的定位器加速度锁定房间竖直方向，使左右转头绕重力方向旋转。锁定后不会持续拉平真实的歪头动作。已有的手柄平面校准用于确定定位器安装角。未保存安装角时，用初始朝向估计俯仰角。应用地面校准后优先使用地面参考。

如果正视前方仍有固定偏斜，进入 **Huawei 6DoF Kit → 画面水平微调**。哪一侧低就抬高哪一侧，每次 0.25°，范围 ±5°，自动保存。「微调归零」保留自动调平和手柄校准。

运行时以 180 Hz 采样陀螺仪预测，分散视觉角度修正。按相机帧间隔插值平移，连续同向移动时减少平滑。原生驱动对显示时刻最多预测 25 ms，历史查询保留曝光时刻的位姿。转头时适当减少相机坐标中的握点平滑，改在房间坐标中过滤短时小跳动。

把 `tools/HeadMotionTest.java` 加入上述静止测试的 javac 参数，执行 `java -cp "$out/hand-tests" org.freedesktop.monado.openxr_runtime.HeadMotionTest`。覆盖匀速横移、左右转头、自动调平、手动微调，以及有无手柄校准时的握点高度。

Y700 上的 [V5 转头记录](app/build/monado-preview/y700-jitter-v5-turn2.csv) 中，头显跟踪 1,207/1,207，双手同时跟踪 1,111/1,207（92.0%）。[V5 横移记录](app/build/monado-preview/y700-jitter-v5-slide.csv) 中头显跟踪 1,210/1,210，双手同时跟踪 1,204/1,210（99.5%）。横移记录中也有转头。转头时仍记录到横滚角变化，无法单凭 OpenXR 数据区分实际歪头和估计误差。手柄离开视场或遮挡时间较长时仍会过渡到估算位置。两次查询的步长包括真实动作，不能当成纯抖动。

如果套件页一直没有背景点、双手同时显示「估算」，请先确认两个镜头之间的前方没有近处遮挡。两路相机都能看到画面，也可能没有足够的共同背景来建立空间定位。

### 双手回放验证

[StereoHandsRangeTest](tools/StereoHandsRangeTest.java) 用实测相机标定和原厂灯环模型生成 29～64 厘米的往返轨迹。每只手独立测试 101 帧，中间 60 帧限制一路相机只能看到 4 颗灯。测试还覆盖单侧画面缺失、全黑画面、时间戳异常、遮挡后深度突变、历史匹配过期及重新识别。合成图像的误差不能代表实机精度。

Y700 佩戴样本 app/build/hands/dual/kit-hands-optical.pxc.z 共 154 对短曝光帧。Y700 本机回放时，加入连续匹配前后左手均匹配 151 帧，右手由 134 帧提高到 154 帧，双手同时匹配由 131 帧提高到 151 帧（85.1% → 98.1%）。这段未交叉的运动中，两者同时出现时的左右次序一致。该样本参与算法调试。回放只统计图像匹配，未经过实时 130 ms 时限和头显参考检查。

首次加入连续匹配时，Y700 上每版各回放三次，匹配帧数每次相同。新版单帧检测耗时中位数为 6.3～6.9 ms，P95 为 11.1～11.5 ms，仅计检测函数，不含读取、解压、USB 和应用渲染。后续加入全部共视点优化后，Y700 再回放三次，仍为 151/154 帧双手匹配，中位数为 7.9～8.6 ms，P95 为 14.1～14.6 ms。两组回放的设备负载没有控制。回放 CSV 中 left、right 为每手两路共同匹配的灯数，末尾四列为每手每路匹配的灯数。

运行下列命令需要本机忽略目录内的实测数据及预览 APK。

```powershell
$src = 'app/src/main/java/org/freedesktop/monado/openxr_runtime'
$out = 'app/build/monado-preview'
$sample = 'app/build/hands/dual/kit-hands-optical.pxc.z'
javac --release 17 -encoding UTF-8 -d "$out/hand-tests" "$src/StereoHands.java" "$src/Cv10KitCalibration.java" "$src/Cv10KitReport.java" "$src/GyroPose.java" "$src/OpticalHands.java" "$src/PlaneCalibration.java" "$src/ParallaxRuntimePose.java" tools/PlaneCalibrationTest.java tools/OpticalHandsTest.java tools/StereoHandsReplay.java tools/StereoHandsTest.java tools/StereoHandsRangeTest.java
java -cp "$out/hand-tests" org.freedesktop.monado.openxr_runtime.OpticalHandsTest
java -cp "$out/hand-tests" org.freedesktop.monado.openxr_runtime.PlaneCalibrationTest
java -cp "$out/hand-tests" org.freedesktop.monado.openxr_runtime.StereoHandsReplay $sample "$out/Parallax-Monado-preview.apk" > "$out/dual-replay.csv"
java -cp "$out/hand-tests" org.freedesktop.monado.openxr_runtime.StereoHandsTest $sample "$out/Parallax-Monado-preview.apk"
java -cp "$out/hand-tests" org.freedesktop.monado.openxr_runtime.StereoHandsRangeTest $sample "$out/Parallax-Monado-preview.apk"
```

## 目前的探针

独立的 Android 应用匹配原厂模组 `12d1:3a09`，通过 Android 的相机及 USB 授权读取定位器。采样期间占用对应 USB 接口，结束后释放。

- 「采样定位器 USB 视频」通过 UVC Probe/Commit 协商视频，从接口 1 的 Bulk IN `0x81` 采样四秒。应用私有目录内的 `frame-trace.csv` 记录帧号、设备时间戳、曝光和 A/B 字段，`sample-frame.bin` 保存曝光最长的完整帧。
- 「测试实时头显 SLAM」读取定位器的 EEPROM 标定，通过接口 2 的 HID 和接口 1 的 UVC 同时采集头显 IMU 和双目灰度帧，向 Android 上的华为头部 SLAM 送入长曝光双目帧。采样约 15 秒，`head-pose-trace.csv` 记录有效位姿的位置（米）和旋转四元数，`head-slam-trace.csv` 记录帧时间、亮度、IMU 与位姿查询结果。勾选保存回放时，应用额外在私有目录生成 `head-replay.pxl`，包含本次标定、双目灰度图和 IMU。本次回放文件约 137 MB。此入口需要下面列出的本地库。
- 「回放上次录像（双目定位）」用 Android 本机的 OpenCV 处理 `head-replay.pxl`。输出 `replay-stereo-pose.csv`，格式与电脑的位姿 CSV 一致，另附单帧计算耗时。匹配不足的帧保留时间戳，位姿列留空。
- 「测试实时双目定位」读取定位器的长曝光画面、出厂标定与头部 IMU。双目估计位置和旋转，陀螺仪在两次视觉测量之间以 90 Hz 输出旋转，位置沿用最近一次双目结果。超过 250 ms 无有效视觉结果，或 IMU 采样出现超过 20 ms 的间隔时，预测停止输出，直到得到新的有效视觉参考。USB 诊断保存在 `live-uvc-trace.csv`。
- 实时与回放各生成 `*-stereo-pose.csv`、`*-gyro-pose.csv` 和 `*-gyro-check.csv`。后两者分别记录 90 Hz 样本，以及上一帧经陀螺仪推进、直接保持上一帧两种方式与下一次视觉测量的角度差。陀螺仪 CSV 同时包含相机原点和定位器 IMU 原点的位姿，后者使用出厂刚体外参，参考坐标系依附于视觉关键帧。
- 「检查 OpenXR 头显位姿」使用当前 Broker 选中的运行时启动无图形 OpenXR 会话，通过 `xrLocateSpace` 在 LOCAL 和可用的 STAGE 空间查询 VIEW 位姿，分别记录位置、旋转和跟踪标志。诊断保存至 `openxr-pose.csv`。

## Y700 基线

- Android 16、ARM64，已有 Monado CV10 `0.1.4-rc.9` 和 OpenXR 出画。
- 在原装线连接时，Y700 同时枚举了出画和 Par-CG012。Camera2 只列出平板自带摄像头。
- USB 描述符声明 UVC 1.1、`640×481 YUY2`。实测每帧 615,680 字节，布局为左右拼接的两张 640×480 灰度图和一行元数据。明亮场景中有 93 个特征匹配通过双目几何一致性检查。
- 按 UVC 帧边界组包后，一次四秒采样收到 174 个可用帧、7 个不完整帧、0 个无效 UVC 头、0 个重复或倒退的设备时间戳。设备时间戳加各自曝光时长后，相邻帧的典型间隔约 22 毫秒。发送给 SLAM 的仍是设备原始时间戳及独立的曝光时长。
- Monado 采到 4,981 条头显 HID 报告，并读到 990 字节的定位器标定。两路相机的去畸变模式和模型均为 `2`。仓库中的 [Monado 标定补丁](patches/monado-cv10-model-2.patch) 保留这两个字段，编码结果已与华为原厂 Windows 解码器对照。Android 原厂库用修正后的标定成功初始化并接收了离线测试的 6 条 IMU 和 2 个空白双目帧。
- 一次用户横移采样向原厂库送入 14,973 条 IMU 和 663 个双目帧，仍无有效位姿。后续诊断确认 `nativePose` 始终返回 `-1`，短曝光帧的双目亮度中位数均为 3/255。长曝光帧约为 15 Hz，与出厂标定帧率一致。
- 后续横移采样仅送入 222 个长曝光双目帧和 14,898 条 IMU。Android 原厂 SLAM 和 Windows 原厂 SLAM 离线回放均未输出有效位姿。
- 同一段回放用 OpenCV 鱼眼去畸变、双目三角化、PnP 估计相机位姿。参考帧初始化了 212 个候选地图点，222 帧均解出位置和旋转，静置段到移动后平台段的估计位移约 23.2 厘米。这个结果来自一段录制和固定关键帧，尚未验证绝对精度、头显坐标、实时性能或 OpenXR 位姿。
- Android 版在 Y700 回放同一段数据得到 222/222 个位姿，同样选中第 8 帧并得到 212 个地图点。估计位移为 23.0 厘米，与电脑结果的逐帧位置差 P95 为 2.0 mm，旋转差 P95 为 0.15°。四线程的单帧计算耗时中位数 35.4 ms，P95 为 37.6 ms。
- 修正实时视频时间戳过滤后，一次 15 秒采样收到 203 个长曝光帧和 14,978 条 IMU，处理队列丢帧为零。该静态场景只找到 16 个可用地图点，未达到当前建立实时参考所需的 24 个。
- 之后在明亮书架前实时横移的测试收到 200 个长曝光帧及 14,992 条 IMU，处理队列丢帧为零。参考初始化后有 185/185 个可用相机位姿，建立了 128 个地图点。视觉计算耗时中位数 33.6 ms、P95 53.5 ms。轨迹从稳定起点过渡到稳定终点，两端的位移估计为 16.9 厘米。全程 USB 帧到达间隔中位数 66.6 ms、P95 133.4 ms，后者包含取流阶段跳过不完整帧的间隔。样本没有尺量的位移基准。
- 加入陀螺仪后，上次录像在 Y700 输出 1,343 条 90 Hz 姿态，222/222 个视觉位姿有效。在新一轮实时转头测试中，199/199 个视觉位姿有效，另输出 1,215 条姿态，间隔 11.11 ms。以随后到达的视觉测量作参照，实时测试角差 P95 约为 0.45°，直接沿用上一帧时约为 1.08°。这是帧间内部对照，绝对角度精度和显示延迟需要独立测量。

## 构建

用 Android Studio 打开本目录，或使用 **JDK 17、Gradle 8.13、Android SDK Platform 36** 执行 `gradle :app:assembleDebug`。生成的调试 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`，包名 `dev.parallax.cv10`，可与现有 Monado 并行安装。

本机也可运行 `tools/build_debug.ps1`，使用便携 JDK 17、Android SDK Platform 36 和 Build Tools 36.0.0 构建 ARM64 调试 APK，输出到 `app/build/manual/Parallax-debug.apk`。本地 `.toolchain/opencv/` 需要从 [OpenCV 4.12.0 的 Android AAR](https://central.sonatype.com/artifact/org.opencv/opencv/4.12.0) 解包 `classes.jar` 和 `jni/arm64-v8a/` 下的 `libopencv_java4.so`、`libc++_shared.so`。Gradle 构建会自动解析同一个依赖。

实时 SLAM 入口使用本机已有的 Monado CV10 `0.1.4-rc.9` 安装包中的两个 ARM64 文件：

| APK 中的路径 | 本地构建路径 |
| --- | --- |
| `assets/cv10-kit-sdk/libarvr_slam.so` | `.toolchain/vendor/assets/cv10-kit-sdk/libarvr_slam.so` |
| `lib/arm64-v8a/libcv10-kit-slam.so` | `.toolchain/vendor/jniLibs/arm64-v8a/libcv10-kit-slam.so` |

本地库目录已被 Git 忽略。应用中 `org.freedesktop.monado.openxr_runtime` 包的 CV10 适配代码来自 [Monado CV10 2a4d767](https://github.com/RayforLoy/Monado_CV10/tree/2a4d76716acab6e86c99f91403bdb3e3130083da)，源码保留 GPL-3.0-or-later 标记。最终目标是在 Monado 的 OpenXR 跟踪入口验证真实头显平移和左右手柄位姿。

## Monado 预览

[运行时补丁](patches/monado-parallax-runtime.patch) 将「启用 Parallax 头显定位」接入现有头显查询入口。它通过 USB 直接采集定位器 UVC 与 HID，连续运行双目和陀螺仪估计，按原厂头显刚体外参转换姿态，并把定位器设备时间映射到 Android `System.nanoTime()`。启动时请让眼镜处于正常佩戴方向，首个视觉关键帧建立本次会话的参考方向。视觉失效后，定位服务停止提供有效位置，等待同一参考重新可用。

- 源码构建可将补丁和 Parallax 的 Java 源码放到 Monado `2a4d767` 检出目录。运行 `python tools/stage_monado.py <Monado checkout>` 后，按上游说明构建 ARM64 的独立进程包。该路径的应用 ID 为 `dev.parallax.monado.out_of_process`。
- 本机联调预览使用公开的 rc.14 ARM64 预览 APK，程序验证发布 SHA-256 后替换指定 Java 类，并加入官方 OpenCV Android 库。双手柄指向版本使用带有本项目补丁的 OpenXR 服务及客户端库。此版本使用上游预览包 ID `org.cv10.monado.out_of_process.launcher_preview`，在 Broker 显示为 **Parallax XR**。预览产物为 `app/build/monado-preview/Parallax-Monado-preview.apk`。
- `tools/build_monado_preview.py` 使用本地 JDK 17、Platform 35、Build Tools 36、OpenCV AAR 解包文件，同一提交的 Java 源码和 dexlib2 2.5.2。原厂二进制及本地签名保留在忽略的工具目录和调试产物中。
- Y700 的无图形 OpenXR 客户端对照中，旧版 rc.9 的 647 次查询均返回旋转跟踪，位置跟踪为零。启动 Parallax XR 定位服务并建立双目参考后，657 次 `xrLocateSpace` 查询均返回位置和旋转跟踪标志。用于复测的 CSV 位于 `app/build/monado-preview/y700-openxr-preview.csv`。
- 最终预览修复了参考就绪提示的时钟检查。未修改的 Khronos hello_xr 在该预览进入 `XR_SESSION_STATE_FOCUSED`，CV10 外显的双目画面截图保存在 `app/build/monado-preview/y700-hello-xr.png`。hello_xr 的中央方块使用 VIEW 空间，观察平移时应看场景坐标系中的边缘方块。[hello_xr 参考空间源码](https://github.com/KhronosGroup/OpenXR-SDK-Source/blob/release-1.1.65/src/tests/hello_xr/openxr_program.cpp)
- 外显截图复现了大面积绿色多边形。CV10 原驱动要求相对地面的头部高度，关闭 6DoF 时实测 STAGE 眼高约 1.49 米。Parallax 预览先前直接发布关键帧相对位移，使初始头部落在地面原点。新版把 Monado 的眼高设置加到视觉位移，默认 1.50 米。该默认值用于参考空间，实际眼高取决于用户设置。
- 新版逐步合入视觉角度校正，保留陀螺仪的快速转动响应，并按位移幅度平滑平移。在同一次录像的前 3 秒，用同样的 90 Hz 时间戳回放，新旧方案的相邻位置变化 P95 为 0.63 和 2.84 毫米，角度变化 P95 为 0.23° 和 0.26°。数值反映同段数据的输出抖动，佩戴感受和显示延迟仍需实测。
- 新版在 Y700 重建双目参考后，653 次 OpenXR 查询均在 LOCAL 和 STAGE 返回位置及旋转跟踪标志，STAGE 眼高中位数为 1.498 米。随后的 hello_xr 外显抽样 12 张，均未出现此前的大面积绿色区域。位姿、截图和绿色区域统计分别保存在 `app/build/monado-preview/y700-stage-stabilized.csv`、`y700-green-retest-00.png` 和 `y700-green-retest.csv`。
- 双目参考缺失时，旧逻辑的 647 次 OpenXR 查询都把 STAGE 眼高报告为 0 米，hello_xr 外显的 10 张截图中，强绿色像素占 13.239% 至 25.083%。[失跟回退补丁](patches/monado-cv10-head-fallback.patch) 保留最近的光学位置，并把原有 USB IMU 旋转对齐到最近的光学方向。尚未建立光学参考时使用配置的眼高。回退期间 OpenXR 保留位置有效标志，撤掉位置追踪标志。更新后，无双目参考的 642 次查询均保持 1.50 米眼高，10 张外显截图中的强绿色像素降至 0.181% 至 0.184%。复测位姿和截图统计位于 `app/build/monado-preview/y700-fallback-fix-pose.csv`、`y700-fallback-fix-green.csv`。

## 原厂左右手柄

### 3DoF 指向预览

[HandPointer](app/src/main/java/org/freedesktop/monado/openxr_runtime/HandPointer.java) 对两路 HID 分别按设备时间积分，静置时估计陀螺仪零偏，以重力校正倾斜。超过 100 ms 的设备时间间隔会重建参考。按下摇杆 700 ms 并保持稳定时更新回正序号。原生驱动在回正后获取头显的水平朝向，按左右肩和伸臂偏移估计握持点，射线起点相对握持点向前 69 mm、向上 20 mm。手柄姿态类型 2 表示该模式，类型 1 保留给原厂光学路径。模拟位置保留 POSITION_VALID，清除 POSITION_TRACKED。

Parallax「检查 OpenXR 头显与手柄」会分别查询左右 grip 和 aim，并在 openxr-pose.csv 中保存各自的 flags、位置和四元数。Y700 首次静态验证有 1,167 次完整查询，四个空间的 flags 均为 7（旋转有效且受到跟踪，位置有效）。动态实测两只扳机均达到 100%。首次佩戴发现俯仰反向，修正两侧传感器横轴后，用户在 Wolvic 确认上下左右指向和扳机点击正常。外显截图见 app/build/monado-preview/y700-wolvic-dual-ray-corrected.png。

在项目根目录用 JDK 17 运行方向、回正、断流和零偏检查：

```powershell
$src = 'app/src/main/java/org/freedesktop/monado/openxr_runtime'
javac --release 17 -encoding UTF-8 -d app/build/hand-tests "$src/HandPointer.java" "$src/Cv10KitReport.java" "$src/GyroPose.java" tools/HandPointerTest.java
java -cp app/build/hand-tests org.freedesktop.monado.openxr_runtime.HandPointerTest
```

### 光学定位研究和输入验证

Parallax 的「采样原厂双手柄」在同一次采集中保存左右手柄的 HID 报告、定位器和手柄标定，以及用于看清红外 LED 的短曝光双目帧。Android 私有文件可用 `adb exec-out run-as dev.parallax.cv10 cat files/kit-hands.csv` 和 `adb exec-out run-as dev.parallax.cv10 cat files/kit-hands-optical.pxc.z` 读取。每次采样会更新这两份文件。暂停 OpenXR 定位服务后再采样，让探针取得定位器的 USB 接口。

首段实机样本有 1,985 条左手和 1,995 条右手报告，均包含可变的摇杆坐标、按键和 IMU。两只手柄的 EEPROM 中 16 个 LED 坐标全部为零，IMU 外参有效。预览的标定编码保留原厂左右 LED 几何，并应用实机 IMU 外参。离线回放在同一只相机内匹配到了最多 8 个 LED，可得到相对相机的候选三维位置与方向。相似的左右模型都可能拟合同一组亮点，CSV 中的 `model` 表示尝试的模型。

居中采样包含 195 对短曝光画面。两只手柄的扳机都报告了 `0/25/50/75/100` 五档值，左握把也达到 100，右握把这一段只报告接触变化。使用 `--stereo` 时，工具使用反投影与双目外参生成米制三角形，只保留在两路都能匹配同一批 LED 的位姿。离线回放在 136 对画面中找到候选位姿，最多有 8 颗 LED 在两颗相机中同时匹配。结果位于 `app/build/hands/centered/stereo-poses-full.csv`。

### OpenXR 手柄兼容与华为原厂模型

原厂 6DoF 套件按应用提供的绑定自动选择手柄配置。默认顺序为华为 6DoF、Oculus Touch、Khronos Generic Controller、Khronos Simple Controller。无需修改普通 OpenXR 应用。支持的操作取决于应用提供的绑定。握持、瞄准、扳机、握把、摇杆和按键由运行时映射，手柄外观和射线由应用绘制，网页也可绘制自己的模型。Grip Surface 暂按握持姿态近似。未实现震动。

- [华为 6DoF 交互配置](patches/monado-cv10-kit-profile.patch) 单独注册 `/interaction_profiles/huawei/6dof_controller`，与华为单手柄路径分开。客户端需启用 `XR_HUAWEI_controller_interaction` 并提交对应绑定。
- Y700 上的 CV10 版 Wolvic 1.11 对 CV10 选择单手柄映射，连接双手柄时两侧最终使用 Simple，显示通用模型。可直接使用原版浏览器。想看它内置的华为左右模型时，使用单独的 **WVR 6D** 兼容测试版。原版与测试版的浏览数据相互独立。测试版采用本地调试签名，仅供设备适配测试，不会随原版自动更新。
- 运行 `python tools/build_wolvic_kit.py <原版Wolvic-1.11-aosp-release.apk>`，输出 `app/build/wolvic-kit/WVR-6D.apk`。构建脚本只支持已验证哈希的 CV10 版输入文件，使用独立包名 `dev.parallax.wvr1`，保留原版的模型资源，切换 CV10 的内置设备选项。仅安装此浏览器无法替代运行时的华为双手柄支持。

在应用补丁后的源码树上运行 `python tools/check_kit_profile.py <Monado源码目录> --apk <预览APK>`，检查手柄绑定及打包结果。检测工具的 OpenXR 按钮点按测试 Touch，长按测试 Generic，结束时显示左右实际选中的交互配置。两者分别输出 `openxr-pose.csv` 和 `openxr-generic.csv`。

[手柄输入补丁](patches/monado-cv10-hand-inputs.patch) 在原厂套装设备上增加扳机、握把和摇杆，支持应用选择 Touch 兼容绑定，并保留 Simple Controller 绑定。运行时根据定位器的 USB 枚举注册双手柄，让后续唤醒的按键数据可以进入已打开的 OpenXR 会话。Parallax 头显定位服务从同一个 HID 流采集输入，套件页面分别显示是否读到左右手柄数据。相机追踪质量下降时仍可继续读手柄输入。后续光学实验模式已接入实时双目位置。

Y700 的 OpenXR 应用端实测共 653 次查询，左右扳机和握把均读到 `0/0.25/0.5/0.75/1`，两只摇杆的两个轴均有输入。626 次查询同时收到头显位置及旋转跟踪标志。逐次记录在 `app/build/monado-preview/y700-openxr-hand-actions.csv`。预览根据实测的摇杆回中偏移，对原点附近施加 15% 的径向死区。安装后复测 648 次，两个摇杆静置时始终返回零，639 次同时返回头显位置及旋转跟踪标志。本机 hello_xr 进入了 `XR_SESSION_STATE_FOCUSED`。

本地预览可用 `tools/build_monado_preview.py --native-libraries <目录> <原版预览 APK>` 同时打包重新构建的 `libmonado-service.so` 和 `libopenxr_monado.so`。构建这两项时将 `XRT_ANDROID_PACKAGE` 设为 `org.cv10.monado.out_of_process.launcher_preview`，保持 NDK ABI 与原版预览一致。Parallax 的「检查 OpenXR 头显与手柄」同时记录头显位姿，在约 15 秒内分别显示左右手柄的 OpenXR 输入状态、扳机和握把百分比，以及摇杆 X/Y 数值。

修复按 USB 设备注册后，Y700 套件页显示左右 HID 都在收数据。OpenXR 检查页的 1,161 次采样均收到左右手柄的三项输入状态。当时双目参考尚未就绪，头显继续输出旋转。记录位于 `app/build/monado-preview/y700-hand-monitor-after-registration.csv`。

```powershell
python tools/inspect_hands.py app/build/hands/kit-hands.csv app/build/hands/kit-hands-optical.pxc.z
python tools/replay_hands.py app/build/hands/kit-hands-optical.pxc.z .toolchain/monado-tools/Monado-CV10-0.1.4-rc.14-arm64-v8a.apk app/build/hands/kit-hands-pose.csv
python tools/replay_hands.py app/build/hands/centered/kit-hands-optical.pxc.z .toolchain/monado-tools/Monado-CV10-0.1.4-rc.14-arm64-v8a.apk app/build/hands/centered/stereo-poses.csv --stereo
```

手柄回放需要 Python 3、NumPy 和 OpenCV。位姿 CSV 按定位器时钟输出相机坐标中的米制平移、Rodrigues 旋转向量、参与拟合的 LED 索引和像素重投影误差。

## 离线回放

使用 ADB 的 `exec-out run-as dev.parallax.cv10 cat files/head-replay.pxl` 二进制输出读取捕获文件。回放数据保存在本机的忽略目录 `.toolchain/`。用 Python 3、NumPy 和带 SIFT 的 OpenCV 运行视觉估计：

```powershell
python tools/stereo_pose.py .toolchain/upstream/head-replay.pxl --stride 1 --output app/build/manual/stereo-pose-full.csv
```

CSV 输出相对固定关键帧的相机位置（米）、Rodrigues 旋转向量（弧度）和 PnP 内点数。复核原厂库时，`tools/replay_head.py` 需要 64 位 Windows Python、原厂 PC 助手的 `win64` 目录和 EVO 的 [probe-slam-head.py](https://github.com/RayforLoy/HUAWEI_CV10_EVO/blob/codex/cv10-phase1/controller/probe-slam-head.py) 路径。Y700 已验证双目位置与陀螺仪旋转预测。接入 Monado 还需要对齐定位器时钟与 OpenXR 查询时钟、核对头显参考坐标，并验证失跟后的重定位。

[EVO 套件协议](https://github.com/RayforLoy/HUAWEI_CV10_EVO/blob/codex/cv10-phase1/controller/kit-6dof-protocol.md) · [Android USB Host](https://developer.android.com/develop/connectivity/usb/host)
