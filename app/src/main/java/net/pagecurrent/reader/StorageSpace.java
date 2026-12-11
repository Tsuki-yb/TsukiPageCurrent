package net.pagecurrent.reader;

import android.system.ErrnoException;
import android.system.OsConstants;
import java.io.IOException;
import java.util.function.LongSupplier;

final class StorageSpace {
    private static final long RESERVE_BYTES = 64L * 1024 * 1024;
    private final LongSupplier available;

    StorageSpace(LongSupplier available) { this.available = available; }

    long availableBytes() { return available.getAsLong(); }

    void requireForNewFile() throws IOException {
        if (availableBytes() < RESERVE_BYTES) throw new Full();
    }

    static boolean isFull(Throwable failure) {
        for (Throwable issue = failure; issue != null; issue = issue.getCause()) {
            if (issue instanceof Full || (issue instanceof ErrnoException errno && errno.errno == OsConstants.ENOSPC)) return true;
            String message = issue.getMessage();
            if (message != null && (message.contains("[Errno 28]") || message.contains("ENOSPC")
                    || message.contains("No space left on device"))) return true;
        }
        return false;
    }

    private static final class Full extends IOException {
        Full() { super("Insufficient free space for temporary files"); }
    }
}
