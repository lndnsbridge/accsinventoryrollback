package dev.accs.inventoryrollback;

import java.nio.file.*;
import java.nio.channels.FileChannel;
import java.nio.ByteBuffer;
import java.io.IOException;

public final class AtomicFiles {
    private AtomicFiles() {}
    public static void write(Path target, byte[] bytes, boolean replace) throws IOException {
        Files.createDirectories(target.getParent());
        Path temp = Files.createTempFile(target.getParent(), ".accsir-", ".tmp");
        try {
            try (FileChannel c = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                ByteBuffer b = ByteBuffer.wrap(bytes); while (b.hasRemaining()) c.write(b); c.force(true);
            }
            if (!replace && Files.exists(target)) throw new FileAlreadyExistsException(target.toString());
            // Deliberately no non-atomic fallback: failure must leave the previous file intact.
            if (replace) Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            else Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
        } finally { Files.deleteIfExists(temp); }
    }
}
