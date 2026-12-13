package org.freedesktop.monado.openxr_runtime;

import java.io.*;
import java.nio.file.*;
import java.util.zip.*;

/** Optional regression for the Y700 worn dual-controller capture. */
public final class StereoHandsTest {
    public static void main(String[] args) throws Exception {
        try (var in = new DataInputStream(new BufferedInputStream(new InflaterInputStream(
                Files.newInputStream(Path.of(args[0])),new Inflater(),65536)));
             var apk = new ZipFile(args[1])) {
            if (in.readInt() != 0x50584331) throw new IOException("Expected PXC1");
            byte[] locator = in.readNBytes(in.readInt());
            for (int i = 0; i < 2; i++) in.skipNBytes(in.readInt());
            var config = apk.getInputStream(apk.getEntry("assets/cv10-kit-sdk/hand-config.bin")).readAllBytes();
            var tracker = new StereoHands(locator, config);
            byte[] a = new byte[640*480], b = a.clone();
            int both = 0, total = 0, reversed = 0;
            double maxLift = 0, maxReach = 0;
            while (true) {
                try { in.readLong(); } catch (EOFException end) { break; }
                long time = in.readLong();
                in.skipNBytes(6);
                in.readFully(a);
                in.readFully(b);
                if (total == 0) {
                    var noDepth = tracker.detect(a.clone(),new byte[b.length], time-1);
                    if (noDepth.left()!=null || noDepth.right()!=null) throw new AssertionError("monocular match");
                }
                var pair = tracker.detect(a, b, time);
                ++total;
                var l = pair.left();
                var r = pair.right();
                if (l == null || r == null) continue;
                if (l.center().y() >= r.center().y()) reversed++;
                if ((l.leftMask() & r.leftMask()) != 0 || (l.rightMask() & r.rightMask()) != 0)
                    throw new AssertionError("same image point used twice");
                maxLift = Math.max(maxLift, r.center().x()-l.center().x());
                maxReach = Math.max(maxReach, l.center().z()-r.center().z());
                both++;
            }
            System.out.printf("Frames %d, dual %d, reversed %d, max relative lift %.3f m, reach %.3f m%n",
                    total,both,reversed,maxLift,maxReach);
            if (total!=154 || both<148 || reversed!=0 || maxLift<0.1 || maxReach<0.1)
                throw new AssertionError("worn Y700 recording regression");
        }
    }
}
