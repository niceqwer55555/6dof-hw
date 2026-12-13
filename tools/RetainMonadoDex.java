import java.io.File;
import java.util.HashSet;
import java.util.Set;
import org.jf.dexlib2.DexFileFactory;
import org.jf.dexlib2.Opcodes;
import org.jf.dexlib2.writer.io.FileDataStore;
import org.jf.dexlib2.writer.pool.DexPool;

/** Keeps the released preview classes except for the explicitly supplied source replacements. */
final class RetainMonadoDex {
    public static void main(String[] args) throws Exception {
        if (args.length < 4) throw new IllegalArgumentException("input.dex output.dex replacement.dex class...");
        var opcodes = Opcodes.forApi(28);
        var source = DexFileFactory.loadDexFile(new File(args[0]), opcodes);
        var replacement = DexFileFactory.loadDexFile(new File(args[2]), opcodes);
        Set<String> supplied = new HashSet<>();
        for (var cls : replacement.getClasses()) supplied.add(cls.getType());
        DexPool remaining = new DexPool(source.getOpcodes());
        int removed = 0;
        for (var cls : source.getClasses()) {
            String type = cls.getType();
            boolean replace = supplied.contains(type);
            for (int i = 3; i < args.length && !replace; i++) {
                replace = type.equals(args[i] + ";") || type.startsWith(args[i] + "$");
            }
            if (replace) removed++;
            else remaining.internClass(cls);
        }
        if (removed == 0) {
            java.nio.file.Files.copy(new File(args[0]).toPath(), new File(args[1]).toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } else {
            remaining.writeTo(new FileDataStore(new File(args[1])));
        }
        System.out.println(new File(args[0]).getName() + ": replaced " + removed);
    }
}
