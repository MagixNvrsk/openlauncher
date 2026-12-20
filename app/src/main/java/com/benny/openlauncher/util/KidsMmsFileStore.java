package com.benny.openlauncher.util;

import android.content.Context;
import android.net.Uri;
import android.support.v4.content.FileProvider;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Private on-device storage for raw MMS PDUs. Pending downloads (allowed/pass-through) live in
 * {@code files/mms/pending}; parent-requested quarantined downloads live in
 * {@code files/mms/quarantine} and are removed together with the quarantine entry.
 */
public final class KidsMmsFileStore {
    public static final int MAX_PDU_BYTES = 8 * 1024 * 1024;
    private static final long MAX_PENDING_AGE_MS = 24L * 60L * 60L * 1000L;
    private static final long MAX_QUARANTINE_AGE_MS = 30L * 24L * 60L * 60L * 1000L;

    private KidsMmsFileStore() { }

    private static File mmsRoot(Context context) {
        return new File(context.getFilesDir(), "mms");
    }

    public static File pendingDir(Context context) {
        return new File(mmsRoot(context), "pending");
    }

    public static File quarantineDir(Context context) {
        return new File(mmsRoot(context), "quarantine");
    }

    public static File pendingFile(Context context, int requestId) {
        return new File(pendingDir(context), "dl_" + requestId + ".pdu");
    }

    public static File quarantineFile(Context context, long quarantineId) {
        return new File(quarantineDir(context), "q_" + quarantineId + ".pdu");
    }

    /** Creates an empty file ready to be used as a FileProvider contentUri target. */
    public static boolean prepareDownloadFile(File file) {
        if (file == null) return false;
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) return false;
            if (file.exists() && !file.delete()) return false;
            return file.createNewFile();
        } catch (IOException | SecurityException ignored) {
            return false;
        }
    }

    public static Uri uriFor(Context context, File file) {
        if (context == null || file == null) return null;
        return FileProvider.getUriForFile(context,
                context.getPackageName() + ".provider", file);
    }

    /** Reads a file with a hard size cap; returns null when missing, empty, oversized or unreadable. */
    public static byte[] readBytes(File file, int maxBytes) {
        if (file == null || maxBytes <= 0 || !file.isFile()) return null;
        long length = file.length();
        if (length <= 0L || length > maxBytes) return null;
        InputStream input = null;
        try {
            input = new FileInputStream(file);
            ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.min(length, 64L * 1024L));
            byte[] buffer = new byte[8192];
            int total = 0;
            int count;
            while ((count = input.read(buffer)) != -1) {
                total += count;
                if (total > maxBytes) return null;
                out.write(buffer, 0, count);
            }
            return total == 0 ? null : out.toByteArray();
        } catch (IOException | RuntimeException ignored) {
            return null;
        } finally {
            if (input != null) {
                try { input.close(); } catch (IOException ignored) { }
            }
        }
    }

    public static boolean writeBytes(File file, byte[] data) {
        if (file == null || data == null || data.length > MAX_PDU_BYTES) return false;
        FileOutputStream output = null;
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) return false;
            output = new FileOutputStream(file, false);
            output.write(data);
            output.flush();
            return true;
        } catch (IOException | RuntimeException ignored) {
            return false;
        } finally {
            if (output != null) {
                try { output.close(); } catch (IOException ignored) { }
            }
        }
    }

    public static void deleteQuietly(File file) {
        if (file == null) return;
        try {
            if (file.isFile()) file.delete();
        } catch (RuntimeException ignored) { }
    }

    /**
     * Deletes a file only when it is inside this app's private mms directory.
     * Returns false when an existing file could not be removed.
     */
    public static boolean deletePrivateFile(Context context, String absolutePath) {
        if (context == null || absolutePath == null || absolutePath.length() == 0) return true;
        try {
            File root = mmsRoot(context).getCanonicalFile();
            File target = new File(absolutePath).getCanonicalFile();
            String rootPath = root.getPath();
            if (target.getPath().startsWith(rootPath + File.separator)) {
                if (!target.exists()) return true;
                if (!target.isFile()) return false;
                return target.delete() || !target.exists();
            }
            return true;
        } catch (IOException | RuntimeException ignored) {
            return false;
        }
    }

    /** Best-effort cleanup of stale pending files and old quarantine downloads. */
    public static void cleanupOld(Context context) {
        if (context == null) return;
        long now = System.currentTimeMillis();
        cleanupDirectory(pendingDir(context), now - MAX_PENDING_AGE_MS);
        cleanupDirectory(quarantineDir(context), now - MAX_QUARANTINE_AGE_MS);
    }

    private static void cleanupDirectory(File directory, long cutoffMs) {
        if (directory == null || !directory.isDirectory()) return;
        try {
            File[] files = directory.listFiles();
            if (files == null) return;
            for (File file : files) {
                if (file != null && file.isFile() && file.lastModified() < cutoffMs) {
                    deleteQuietly(file);
                }
            }
        } catch (RuntimeException ignored) { }
    }
}
