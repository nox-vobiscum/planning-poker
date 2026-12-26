package com.example.planningpoker.storage;

import java.io.IOException;

/**
 * The crash-safe replace sequence used for FTP, where a plain STOR overwrites in place and a dropped connection
 * would leave a half-written file. Kept separate from the FTP client so it can be tested without a server.
 *
 * <p>Order: store {@code .tmp}; if the file exists, drop the old {@code .bak} and move the file to {@code .bak};
 * rename {@code .tmp} into place. After any failure the previous version is still readable, either as the
 * main file or as {@code .bak} (readers fall back to it, see {@code FileRoomStore}).
 */
public final class AtomicWrite {

    /**
     * The few remote operations the sequence needs. A negative answer must mean exactly "not found" (or a refused
     * rename/store); every other failure (timeouts, 4xx/5xx replies, broken data connections) must be thrown, so
     * that an unknown state is never mistaken for an empty or damaged one.
     */
    public interface Ops {
        boolean store(String path, byte[] data) throws IOException;
        boolean exists(String path) throws IOException;
        /** Content of the file, or null if it does not exist; throws if it cannot be read. */
        byte[] read(String path) throws IOException;
        boolean rename(String from, String to) throws IOException;
        /** Deletes the file; false if it did not exist; throws on any other failure. */
        boolean delete(String path) throws IOException;
    }

    private AtomicWrite() {}

    public static void run(Ops ops, String path, byte[] data, java.util.function.Predicate<byte[]> currentIsGood)
            throws IOException {
        String tmp = path + ".tmp";
        String bak = path + ".bak";
        if (!ops.store(tmp, data)) throw new IOException("storing the temporary file failed");
        // The new copy must be readable back before anything of the old state is touched.
        if (!java.util.Arrays.equals(data, ops.read(tmp))) throw new IOException("the temporary file does not verify");
        if (ops.exists(path)) {
            byte[] current = ops.read(path); // throws when unreadable: an unknown state is never "damaged"
            if (current != null && currentIsGood.test(current)) {
                ops.delete(bak); // may not exist
                if (!ops.rename(path, bak)) throw new IOException("keeping the backup failed");
            } else {
                byte[] backup = ops.read(bak); // null: no backup; throws when unreadable
                if (backup != null && currentIsGood.test(backup)) {
                    // Damaged main, good backup: keep the backup and do not rotate the damage over it.
                    if (!ops.delete(path)) throw new IOException("removing the damaged file failed");
                } else {
                    // No usable backup: keep even the damaged file (as backup) rather than risk having nothing if
                    // the final rename fails. An unusable old backup is replaced.
                    if (backup != null) ops.delete(bak);
                    if (!ops.rename(path, bak)) throw new IOException("keeping the damaged file failed");
                }
            }
        }
        if (!ops.rename(tmp, path)) throw new IOException("renaming the temporary file failed");
    }
}
