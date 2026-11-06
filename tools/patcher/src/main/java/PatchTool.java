import io.sigpipe.jbsdiff.Diff;
import io.sigpipe.jbsdiff.Patch;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/** Creates a BSDIFF40 patch old -> new and proves it by applying it again. Usage: PatchTool old.apk new.apk out.patch */
public class PatchTool {
    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            System.err.println("usage: PatchTool <old> <new> <out.patch>");
            System.exit(1);
        }
        byte[] oldBytes = Files.readAllBytes(Path.of(args[0]));
        byte[] newBytes = Files.readAllBytes(Path.of(args[1]));
        ByteArrayOutputStream patch = new ByteArrayOutputStream();
        Diff.diff(oldBytes, newBytes, patch);
        ByteArrayOutputStream check = new ByteArrayOutputStream();
        Patch.patch(oldBytes, patch.toByteArray(), check);
        if (!Arrays.equals(check.toByteArray(), newBytes)) {
            System.err.println("verification failed: patched bytes differ");
            System.exit(2);
        }
        Files.write(Path.of(args[2]), patch.toByteArray());
        System.out.println("patch " + patch.size() + " bytes (new apk " + newBytes.length + ")");
    }
}
