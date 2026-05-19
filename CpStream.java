import java.io.*;
import java.nio.file.*;

public class CpStream {
    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            System.err.println("Usage: java CpStream <src> <dst>");
            System.exit(1);
        }
        Path dstPath = Paths.get(args[1]);
        if (Files.isDirectory(dstPath))
            dstPath = dstPath.resolve(Paths.get(args[0]).getFileName());
        try (FileInputStream in = new FileInputStream(args[0]);
             FileOutputStream out = new FileOutputStream(dstPath.toFile())) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1)
                out.write(buf, 0, n);
        }
    }
}
