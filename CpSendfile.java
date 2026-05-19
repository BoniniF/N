import java.nio.channels.*;
import java.nio.file.*;

public class CpSendfile {
    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            System.err.println("Usage: java CpSendfile <src> <dst>");
            System.exit(1);
        }
        Path dstPath = Paths.get(args[1]);
        if (Files.isDirectory(dstPath))
            dstPath = dstPath.resolve(Paths.get(args[0]).getFileName());
        try (FileChannel src = FileChannel.open(Paths.get(args[0]),
                     StandardOpenOption.READ);
             FileChannel dst = FileChannel.open(dstPath,
                     StandardOpenOption.WRITE, StandardOpenOption.CREATE,
                     StandardOpenOption.TRUNCATE_EXISTING)) {
            src.transferTo(0, src.size(), dst);
        }
    }
}
